package dev.voltlog.s25

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

// Only for the landscape on the home page. Nothing here runs unless a page is on screen,
// and the monitoring service never touches it.

enum class Sky { CLEAR, PARTLY, CLOUDY, FOG, RAIN, SNOW, THUNDER }

// code is the WMO weather code that Open-Meteo returns. name is set when the words come from the
// phone's own weather app, and is then shown as it is.
data class Weather(val code: Int, val temp: Double?, val at: Long, val name: String? = null) {
    val sky get() = when (code) {
        0,1 -> Sky.CLEAR
        2 -> Sky.PARTLY
        45,48 -> Sky.FOG
        in 51..67, in 80..82 -> Sky.RAIN
        in 71..77, 85, 86 -> Sky.SNOW
        in 95..99 -> Sky.THUNDER
        else -> Sky.CLOUDY
    }
    // 0 light, 1 moderate, 2 heavy
    val strength get() = when (code) {
        55,63,73,81,95 -> 1
        65,67,75,82,86,96,99 -> 2
        else -> 0
    }
    // The phone's own words, as long as this app speaks the phone's language.
    val label get() = name?.takeIf { Words.likePhone } ?: when (code) {
        0,1 -> tr(R.string.sky_clear)
        2 -> tr(R.string.sky_cloudy)
        45,48 -> tr(R.string.sky_fog)
        56,57,66,67 -> tr(R.string.sky_freezing)
        51,53,55,61 -> tr(R.string.sky_rain_light)
        63 -> tr(R.string.sky_rain)
        65 -> tr(R.string.sky_rain_heavy)
        71,77 -> tr(R.string.sky_snow_light)
        73 -> tr(R.string.sky_snow)
        75 -> tr(R.string.sky_snow_heavy)
        80,81 -> tr(R.string.sky_shower)
        82 -> tr(R.string.sky_shower_heavy)
        85 -> tr(R.string.sky_snow_shower)
        86 -> tr(R.string.sky_snow_shower_heavy)
        in 95..99 -> tr(R.string.sky_storm)
        else -> tr(R.string.sky_overcast)
    }
    val degrees get() = temp?.let { "${it.roundToInt()} °C" }
    val text get() = label + (degrees?.let { " $it" } ?: "")
    fun usable(now: Long) = now - at in -60_000L..KEEP_MS
    companion object { const val KEEP_MS = 3 * 3600_000L }
}

data class Place(val name: String, val area: String, val lat: Double, val lon: Double)

enum class Trouble(private val words: Int) {
    PERMISSION(R.string.sky_no_permission),
    LOCATION(R.string.sky_no_location),
    PHONE(R.string.sky_no_phone),
    NETWORK(R.string.sky_no_network);
    val text get() = tr(words)
}

data class SkyState(
    val on: Boolean = false,
    val asked: Boolean = false, // The home card was answered, do not show it again.
    val widget: Int? = null,    // Set: follow the phone's weather app through its widget
    val place: Place? = null,   // null: use the phone's location
    val weather: Weather? = null,
    val trouble: Trouble? = null,
    val busy: Boolean = false
)

internal object OpenMeteo {
    // One decimal is about 10 km: enough for weather, and it does not give away an address.
    fun forecast(lat: Double, lon: Double) = String.format(Locale.US,
        "https://api.open-meteo.com/v1/forecast?latitude=%.1f&longitude=%.1f&current=weather_code,temperature_2m,precipitation,cloud_cover",lat,lon)
    fun search(name: String) = "https://geocoding-api.open-meteo.com/v1/search?count=10&language=${Words.locale.language}&format=json&name=" +
        URLEncoder.encode(name,"UTF-8")
    fun weather(body: String, now: Long): Weather {
        val c = JSONObject(body).getJSONObject("current")
        // precipitation is the sum over the last interval, normally 15 minutes.
        val hours = c.optDouble("interval",900.0).coerceAtLeast(60.0) / 3600
        val rate = c.optDouble("precipitation").takeIf { it.isFinite() }?.let { it / hours }
        return Weather(seen(c.getInt("weather_code"),rate,c.optDouble("cloud_cover",100.0)),
            c.optDouble("temperature_2m").takeIf { it.isFinite() },now)
    }
    // The service calls 0.1 mm an hour "drizzle", which nobody outside would call rain, and a
    // "shower" may have no water at all. Below RAIN_MM the clouds decide what is drawn.
    private const val RAIN_MM = 0.5
    private const val HOME = "\u4e2d\u56fd" // China, as the service writes it in Chinese. Needless there.
    internal fun seen(code: Int, rate: Double?, cloud: Double): Int {
        val rain = code in 51..67 || code in 80..82
        if (!rain || rate == null || rate >= RAIN_MM) return code
        return if (cloud < 20) 0 else if (cloud < 70) 2 else 3
    }
    fun places(body: String): List<Place> {
        val list = JSONObject(body).optJSONArray("results") ?: return emptyList()
        return List(list.length()) { list.getJSONObject(it) }
            .sortedByDescending { it.optLong("population",0) }
            .map { r ->
                val name = r.getString("name")
                val country = r.optString("country")
                val area = listOf(if (country == HOME) "" else country,r.optString("admin1"),r.optString("admin2"))
                    .filter { it.isNotBlank() && it != name }.distinct().joinToString(" ")
                Place(name,area,r.getDouble("latitude"),r.getDouble("longitude"))
            }.distinctBy { it.name to it.area }
    }
    suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 8000
            // The default one would send the phone's model and build number.
            c.setRequestProperty("User-Agent","VoltLog")
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            c.inputStream.bufferedReader().use { r ->
                val buffer = CharArray(64 * 1024)
                var n = 0
                while (n < buffer.size) {
                    val k = r.read(buffer,n,buffer.size - n)
                    if (k < 0) break
                    n += k
                }
                String(buffer,0,n)
            }
        } finally { c.disconnect() }
    }
}

class WeatherDesk(private val context: Context, private val prefs: () -> SharedPreferences) {
    val state = MutableStateFlow(SkyState())
    // Replaced in tests, which never use the network or a real position.
    internal var http: suspend (String) -> String = OpenMeteo::get
    internal var position: suspend () -> Pair<Double,Double>? = { locate()?.let { it.latitude to it.longitude } }
    val phone = PhoneWeather(context)
    internal var readPhone: suspend (Int,Long) -> Weather? = phone::read
    private val lock = Mutex()
    private var tried = 0L

    fun canLocate() = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    fun load() {
        tried = 0
        val p = prefs()
        state.value = SkyState(p.getBoolean("sky",false),p.getBoolean("skyAsked",false),
            p.getInt("skyWidget",-1).takeIf { it >= 0 },
            runCatching { JSONObject(p.getString("skyPlace",null)!!).let {
                Place(it.getString("name"),it.getString("area"),it.getDouble("lat"),it.getDouble("lon")) } }.getOrNull(),
            runCatching { JSONObject(p.getString("skySeen",null)!!).let {
                Weather(it.getInt("code"),it.optDouble("temp").takeIf { t -> t.isFinite() },it.getLong("at"),
                    it.optString("name").ifEmpty { null }) } }.getOrNull())
    }
    private fun save() {
        val s = state.value
        prefs().edit().putBoolean("sky",s.on).putBoolean("skyAsked",s.asked)
            .putInt("skyWidget",s.widget ?: -1)
            .putString("skyPlace",s.place?.let { JSONObject().put("name",it.name).put("area",it.area)
                .put("lat",it.lat).put("lon",it.lon).toString() })
            .remove("skyNow").putString("skySeen",s.weather?.let { JSONObject().put("code",it.code).put("temp",it.temp)
                .put("at",it.at).put("name",it.name).toString() }).apply()
    }
    fun turnOff() {
        unlink()
        state.update { it.copy(on = false,asked = true,trouble = null,weather = null) }
        save()
    }
    private fun unlink() {
        val old = state.value.widget ?: return
        phone.drop(old)
        state.update { it.copy(widget = null,weather = null) }
    }
    // Follow the phone's weather app from now on. The system has already accepted this widget.
    fun link(id: Int) {
        if (state.value.widget != id) unlink()
        state.update { it.copy(on = true,asked = true,widget = id,place = null,weather = null,trouble = null) }
        tried = 0
        save()
    }
    // Also turns the feature on. null goes back to the phone's own location.
    fun choose(place: Place?) {
        unlink()
        state.update { it.copy(on = true,asked = true,place = place,trouble = null,
            weather = if (place == it.place) it.weather else null) }
        tried = 0
        save()
    }
    suspend fun search(name: String) = OpenMeteo.places(http(OpenMeteo.search(name.trim())))

    suspend fun refresh(force: Boolean = false, now: Long = System.currentTimeMillis()) = lock.withLock {
        val s = state.value
        val fresh = s.weather != null && now - s.weather.at in 0 until (if (s.widget != null) RETRY_MS else FRESH_MS)
        if (!s.on || (!force && (fresh || now - tried in 0 until RETRY_MS))) return@withLock
        tried = now
        state.update { it.copy(busy = true) }
        var found: Weather? = null
        var trouble: Trouble? = null
        try {
            if (s.widget != null) found = readPhone(s.widget,now)
            if (found == null) {
            val at = s.place?.let { it.lat to it.lon } ?: if (canLocate()) position() else null
            if (at == null) trouble = if (canLocate()) Trouble.LOCATION else Trouble.PERMISSION
            else found = OpenMeteo.weather(http(OpenMeteo.forecast(at.first,at.second)),now)
            if (s.widget != null) trouble = if (found != null) Trouble.PHONE else Trouble.PERMISSION
            }
        } catch (e: CancellationException) {
            tried = 0
            throw e
        } catch (e: Exception) {
            trouble = Trouble.NETWORK
        } finally {
            state.update {
                // The user may have switched it off or picked another city meanwhile.
                if (!it.on || it.place != s.place || it.widget != s.widget) it.copy(busy = false)
                else it.copy(busy = false,trouble = trouble,weather = found ?: it.weather)
            }
        }
        save()
    }

    private suspend fun locate(): Location? {
        val m = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.FUSED_PROVIDER,LocationManager.NETWORK_PROVIDER,LocationManager.GPS_PROVIDER)
            .filter { runCatching { m.isProviderEnabled(it) }.getOrDefault(false) }
        fun last(maxAge: Long) = providers.mapNotNull { p ->
            try { m.getLastKnownLocation(p) } catch (e: SecurityException) { null } catch (e: IllegalArgumentException) { null }
        }.filter { System.currentTimeMillis() - it.time < maxAge }.maxByOrNull { it.time }
        last(3600_000L)?.let { return it }
        for (p in providers) {
            val here = withTimeoutOrNull(8000) {
                suspendCancellableCoroutine<Location?> { c ->
                    val stop = CancellationSignal()
                    c.invokeOnCancellation { stop.cancel() }
                    try {
                        m.getCurrentLocation(p,stop,context.mainExecutor) { if (c.isActive) c.resume(it) }
                    } catch (e: SecurityException) { c.resume(null) } catch (e: IllegalArgumentException) { c.resume(null) }
                }
            }
            if (here != null) return here
        }
        return last(24 * 3600_000L)
    }
    companion object {
        const val FRESH_MS = 30 * 60_000L
        const val RETRY_MS = 60_000L
    }
}
