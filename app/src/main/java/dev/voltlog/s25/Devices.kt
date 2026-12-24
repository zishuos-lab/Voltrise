package dev.voltlog.s25

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

// Battery levels of earbuds and other Bluetooth devices. Nothing here knows a brand or a model:
// one level comes from Android, left, right and case from the Bluetooth battery service.
enum class Part(val code: Int,val title: Int) {
    LEFT(0x010D,R.string.part_left), RIGHT(0x010E,R.string.part_right), CASE(0x0110,R.string.part_case)
}
enum class Shape { EARBUDS, HEADPHONES, WATCH, OTHER }

data class Gadget(val name: String,val shape: Shape,val level: Int?,val parts: Map<Part,Int> = emptyMap()) {
    val known get() = level != null || parts.isNotEmpty()
}
// The last thing known about a device, for the widgets. here: this is its level now, not an earlier one.
data class Kept(val gadget: Gadget,val here: Boolean,val at: Long)

internal fun keep(old: List<Kept>,now: List<Gadget>,at: Long): List<Kept> {
    val seen = now.map { g -> if (g.known) Kept(g,true,at) else old.firstOrNull { it.gadget.name == g.name && it.gadget.known }?.copy(here = false) ?: Kept(g,true,at) }
    fun single(g: Gadget) = g.shape == Shape.EARBUDS && (Part.LEFT in g.parts) != (Part.RIGHT in g.parts)
    val gone = old.filter { o -> o.gadget.known && now.none { it.name == o.gadget.name } && at-o.at in 0..DAY_MS &&
        // One earbud alone can go by another name than the pair.
        !(o.gadget.shape == Shape.EARBUDS && now.any { it.shape == Shape.EARBUDS && (single(it) || single(o.gadget)) }) }
    return (seen+gone.map { it.copy(here = false) }).sortedWith(compareBy({ it.gadget.shape },{ it.gadget.name }))
}

// One paired and connected entry. Two earbuds are often two entries, each knowing its own side.
internal data class Found(val name: String,val shape: Shape,val level: Int?,val parts: Map<Part,Int> = emptyMap(),
    val lowEnergy: Boolean = false,val model: String? = null)

// Characteristic Presentation Format (0x2904): format, exponent, unit (2), name space, description (2).
internal fun partOf(format: ByteArray?): Part? {
    if (format == null || format.size < 7 || format[4].toInt() != 1) return null
    val code = (format[5].toInt() and 255) or ((format[6].toInt() and 255) shl 8)
    return Part.entries.firstOrNull { it.code == code }
}

internal fun gather(found: List<Found>): List<Gadget> {
    val rest = found.toMutableList()
    val out = mutableListOf<Gadget>()
    // Earbuds first: a left one and a right one belong together.
    val sided = { f: Found,side: Part,other: Part -> side in f.parts && other !in f.parts }
    for (left in found.filter { sided(it,Part.LEFT,Part.RIGHT) }) {
        val rights = rest.filter { sided(it,Part.RIGHT,Part.LEFT) }
        val right = rights.firstOrNull { it.model != null && it.model == left.model }
            ?: rights.singleOrNull { it.model == null || left.model == null } ?: continue
        rest -= left; rest -= right
        // The entry that also works without Low Energy carries the name the phone shows.
        val main = if (left.lowEnergy && !right.lowEnergy) right else left
        val case = listOfNotNull(left.parts[Part.CASE],right.parts[Part.CASE]).maxOrNull()
        out += earbuds(main.name,left.parts+right.parts+(if (case != null) mapOf(Part.CASE to case) else emptyMap()))
    }
    for (f in rest.toList()) {
        if (f !in rest) continue
        rest -= f
        if (Part.LEFT in f.parts || Part.RIGHT in f.parts) { out += earbuds(f.name,f.parts); continue }
        // The same headphones can be paired twice, once for each kind of Bluetooth.
        val twin = rest.firstOrNull { it.parts.isEmpty() && it.lowEnergy != f.lowEnergy && plain(it.name) == plain(f.name) }
        if (twin != null) rest -= twin
        val main = if (twin != null && f.lowEnergy) twin else f
        val level = main.level ?: f.level ?: twin?.level
        // Only things people carry are worth a line without a number.
        if (level != null || main.shape != Shape.OTHER) out += Gadget(plain(main.name),main.shape,level)
    }
    return out.sortedWith(compareBy({ it.level == null && it.parts.isEmpty() },{ it.shape },{ it.name }))
}
private fun plain(name: String) = name.removePrefix("LE_").removePrefix("LE-")
// Zero for the case means that no earbud has heard from it.
private fun earbuds(name: String,parts: Map<Part,Int>) = Gadget(plain(name),Shape.EARBUDS,null,
    Part.entries.mapNotNull { p -> parts[p]?.takeIf { p != Part.CASE || it > 0 }?.let { p to it } }.toMap())

internal fun shapeOf(deviceClass: Int?): Shape = when {
    deviceClass == null -> Shape.OTHER
    deviceClass == BluetoothClass.Device.WEARABLE_WRIST_WATCH -> Shape.WATCH
    deviceClass == BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET || deviceClass == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES -> Shape.HEADPHONES
    else -> Shape.OTHER
}

data class Nearby(val on: Boolean = false,val asked: Boolean = false,val list: List<Gadget> = emptyList(),
    val read: Boolean = false,val kept: List<Kept> = emptyList())

class DeviceDesk(private val context: Context,private val changed: () -> Unit = {},private val prefs: () -> android.content.SharedPreferences) {
    private val current = MutableStateFlow(Nearby())
    val state = current.asStateFlow()
    internal var reader: suspend () -> List<Found> = { coroutineScope {
        val watches = async { WatchReader(context).read() }
        withWatches(BluetoothReader(context).read(),watches.await())
    } }
    private val one = Mutex()
    private var readAt = 0L
    private var ear: BroadcastReceiver? = null
    // A device came or went since the last reading.
    @Volatile internal var news = false
        private set

    fun allowed() = ContextCompat.checkSelfPermission(context,Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    // Also after the permission was taken away in the phone's settings.
    fun load() {
        val on = prefs().getBoolean("nearOn",false) && allowed()
        val before = current.value.on
        current.update { if (on) it.copy(on = true,asked = prefs().getBoolean("nearAsked",false)) else Nearby(false,prefs().getBoolean("nearAsked",false)) }
        if (before && !on) changed()
    }
    fun turn(on: Boolean) {
        prefs().edit().putBoolean("nearOn",on).putBoolean("nearAsked",true).apply()
        load()
        if (on) { readAt = 0; changed() }
    }
    // Asked only while there is something to show. Needs no permission.
    fun worthAsking() = !current.value.on && !current.value.asked && runCatching {
        context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in wireless }
    }.getOrDefault(false)

    private fun listen(heard: () -> Unit) = object : BroadcastReceiver() { override fun onReceive(c: Context,i: Intent) { heard() } }.also {
        // Bluetooth is not the system itself, so its messages need an exported receiver. All of them are protected.
        ContextCompat.registerReceiver(context,it,IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED); addAction("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED")
        },ContextCompat.RECEIVER_EXPORTED)
    }
    // For the widgets. The caller comes by while the screen is on. Without a widget nothing is read here.
    fun tend(scope: CoroutineScope,wanted: Boolean) {
        val on = wanted && current.value.on
        synchronized(this) {
            if (on && ear == null) ear = listen { news = true }
            else if (!on) { ear?.let(context::unregisterReceiver); ear = null; news = false }
        }
        if (!on || !news && readAt != 0L && SystemClock.elapsedRealtime()-readAt < WIDGET_MS) return
        val settle = news
        news = false; readAt = SystemClock.elapsedRealtime()
        scope.launch { if (settle) delay(SETTLE_MS); refresh() }
    }

    // Runs only while a page that shows the devices is in front.
    suspend fun watch() {
        if (SystemClock.elapsedRealtime()-readAt > STALE_MS) current.update { it.copy(list = emptyList()) }
        val news = Channel<Unit>(Channel.CONFLATED)
        val receiver = listen { news.trySend(Unit) }
        try {
            while (true) {
                refresh()
                if (withTimeoutOrNull(EVERY_MS) { news.receive() } != null) { delay(SETTLE_MS); news.tryReceive() }
            }
        } finally { context.unregisterReceiver(receiver) }
    }
    internal suspend fun refresh() = one.withLock {
        val list = try { gather(withContext(Dispatchers.IO) { reader() }) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { emptyList() }
        readAt = SystemClock.elapsedRealtime()
        val before = current.value
        current.update { if (it.on) it.copy(list = list,read = true,kept = keep(it.kept,list,System.currentTimeMillis())) else it }
        fun shown(n: Nearby) = n.read to n.kept.map { it.gadget to it.here }
        if (shown(before) != shown(current.value)) changed()
    }
    private companion object {
        const val EVERY_MS = 2*60_000L
        const val WIDGET_MS = 5*60_000L
        const val STALE_MS = 5*60_000L
        const val SETTLE_MS = 1500L
        val wireless = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,AudioDeviceInfo.TYPE_BLUETOOTH_SCO,AudioDeviceInfo.TYPE_BLE_HEADSET,AudioDeviceInfo.TYPE_HEARING_AID)
    }
}

// The desk checks the permission before anything here runs.
@SuppressLint("MissingPermission")
internal class BluetoothReader(private val context: Context) {
    private val manager: BluetoothManager? = context.getSystemService(BluetoothManager::class.java)

    suspend fun read(): List<Found> {
        val adapter = manager?.adapter?.takeIf { it.isEnabled } ?: return emptyList()
        return adapter.bondedDevices.orEmpty().filter { ask(it,"isConnected") == true || leLinked(it) }.map { d ->
            val kind = d.bluetoothClass?.deviceClass
            val service = if (leLinked(d)) service(d) else null
            val level = service?.level ?: (ask(d,"getBatteryLevel") as? Int)?.takeIf { it in 0..100 }
            Found(d.alias ?: d.name ?: "Bluetooth",shapeOf(kind),level,service?.parts.orEmpty(),d.type == BluetoothDevice.DEVICE_TYPE_LE,service?.model)
        }
    }
    // Android has these two for apps, but not in the public list. Without them only the battery service is left.
    private fun ask(d: BluetoothDevice,name: String): Any? = runCatching { BluetoothDevice::class.java.getMethod(name).invoke(d) }.getOrNull()
    // Never opens a link of its own: only one that is there already is used.
    private fun leLinked(d: BluetoothDevice): Boolean {
        if (d.type == BluetoothDevice.DEVICE_TYPE_CLASSIC) return false
        if (runCatching { manager?.getConnectionState(d,BluetoothProfile.GATT) }.getOrNull() == BluetoothProfile.STATE_CONNECTED) return true
        if (d.type == BluetoothDevice.DEVICE_TYPE_LE) return ask(d,"isConnected") == true
        return runCatching { BluetoothDevice::class.java.getMethod("isConnected",Int::class.javaPrimitiveType).invoke(d,BluetoothDevice.TRANSPORT_LE) }.getOrNull() == true
    }

    private class Service(val level: Int?,val parts: Map<Part,Int>,val model: String?)
    private sealed interface Step { data class Link(val up: Boolean) : Step; data object Services : Step; class Value(val bytes: ByteArray?) : Step }

    @Suppress("DEPRECATION") // The new form with settings does not exist before Android 17.
    private suspend fun service(d: BluetoothDevice): Service? {
        val steps = Channel<Step>(Channel.UNLIMITED)
        val gatt = d.connectGatt(context,false,object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt,status: Int,state: Int) { steps.trySend(Step.Link(state == BluetoothProfile.STATE_CONNECTED)) }
            override fun onServicesDiscovered(g: BluetoothGatt,status: Int) { steps.trySend(Step.Services) }
            override fun onCharacteristicRead(g: BluetoothGatt,c: BluetoothGattCharacteristic,value: ByteArray,status: Int) { steps.trySend(Step.Value(value.takeIf { status == BluetoothGatt.GATT_SUCCESS })) }
            override fun onDescriptorRead(g: BluetoothGatt,c: BluetoothGattDescriptor,status: Int,value: ByteArray) { steps.trySend(Step.Value(value.takeIf { status == BluetoothGatt.GATT_SUCCESS })) }
        },BluetoothDevice.TRANSPORT_LE) ?: return null
        class Lost : Exception()
        suspend fun next(): Step = steps.receive().also { if (it == Step.Link(false)) throw Lost() }
        suspend fun value(started: Boolean): ByteArray? { if (!started) return null; while (true) (next() as? Step.Value)?.let { return it.bytes } }
        return try {
            withTimeoutOrNull(LIMIT_MS) {
                while (next() != Step.Link(true)) Unit
                if (!gatt.discoverServices()) return@withTimeoutOrNull null
                while (next() != Step.Services) Unit
                var level: Int? = null
                val parts = mutableMapOf<Part,Int>()
                for (s in gatt.services.filter { it.uuid == BATTERY }) {
                    val c = s.getCharacteristic(LEVEL) ?: continue
                    val now = value(gatt.readCharacteristic(c))?.firstOrNull()?.toInt()?.takeIf { it in 0..100 } ?: continue
                    val part = c.getDescriptor(FORMAT)?.let { partOf(value(gatt.readDescriptor(it))) }
                    if (part != null) parts[part] = now else if (level == null) level = now
                }
                val model = if (parts.isEmpty()) null else gatt.getService(INFO)?.getCharacteristic(MODEL)
                    ?.let { value(gatt.readCharacteristic(it)) }?.toString(Charsets.UTF_8)?.trim('\u0000',' ')?.ifEmpty { null }
                Service(level,parts,model)
            }
        } catch (_: Lost) { null } finally { gatt.disconnect(); gatt.close() }
    }
    private companion object {
        const val LIMIT_MS = 8000L
        fun short(code: String): UUID = UUID.fromString("0000$code-0000-1000-8000-00805f9b34fb")
        val BATTERY = short("180f"); val LEVEL = short("2a19"); val FORMAT = short("2904"); val INFO = short("180a"); val MODEL = short("2a24")
    }
}
