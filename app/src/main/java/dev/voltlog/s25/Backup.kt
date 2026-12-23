package dev.voltlog.s25

import android.net.Uri
import android.os.Build
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

// One gzipped JSON file with the records only. No location, device name, serial or
// calibration: another phone must learn its own units again.
private const val FORMAT = "voltrise-records"
private const val FORMAT_VERSION = 2 // 2 adds screen on or off to each point
private const val MAX_SESSIONS = 100_000
private const val MAX_POINTS = 400_000
private const val MAX_BYTES = 256L shl 20
private const val EARLIEST = 1_500_000_000_000L

internal class BackupProblem(message: String) : Exception(message)
private val BROKEN_FILE get() = tr(R.string.backup_broken)

internal data class BackupFile(
    val brand: String, val model: String, val design: Int?, val names: Map<String,Taught>,
    val sessions: List<Session>, val points: List<Point>
) {
    val charges get() = sessions.count { it.kind != 0 }
}

internal object BackupFormat {
    private fun JsonWriter.num(key: String, v: Number?): JsonWriter = name(key).num(v)
    private fun JsonWriter.num(v: Number?): JsonWriter =
        if (v == null || (v is Double && !v.isFinite())) nullValue() else value(v)

    suspend fun write(out: OutputStream, app: String, now: Long, file: BackupFile,
                      points: suspend (suspend (List<Point>) -> Unit) -> Unit) {
        val w = JsonWriter(GZIPOutputStream(out).writer(Charsets.UTF_8))
        w.beginObject().name("format").value(FORMAT).num("version",FORMAT_VERSION).name("app").value(app)
            .num("created",now).name("brand").value(file.brand).name("model").value(file.model)
            .num("design",file.design)
        w.name("names").beginArray()
        file.names.forEach { (k,v) -> w.beginArray().value(k).value(v.name).value(v.at).endArray() }
        w.endArray().name("sessions").beginArray()
        for (s in file.sessions) {
            w.beginObject().num("start",s.start).num("kind",s.kind).num("initial",s.initial)
                .num("initialCount",s.initialCount).num("last",s.last).num("mono",s.mono).num("level",s.level)
                .num("counter",s.counter).num("lastMa",s.lastMa).name("screen").value(s.screen)
                .num("maxTemp",s.maxTemp).num("span",s.span).num("screenTime",s.screenTime)
                .num("netIntegral",s.netIntegral).num("covered",s.covered).num("verified",s.verified)
                .name("counterOk").value(s.counterOk).num("countChanges",s.countChanges)
                .name("mode").value(s.mode.name).name("basis").value(s.basis.name)
                .num("evidenceWatts",s.evidenceWatts).num("peakW",s.peakW)
                .name("interrupted").value(s.interrupted).num("capacity",s.estimatedCapacity)
                .name("notified").value(s.notified).name("signals").value(s.signals).endObject()
        }
        w.endArray().name("points").beginArray()
        points { rows ->
            for (p in rows) w.beginArray().num(p.time).num(p.level).num(p.ma).num(p.temp).num(p.mv)
                .num(p.plugged).num(p.raw).num(p.counter)
                .num(p.screen?.let { if (it) 1 else 0 }).endArray()
        }
        w.endArray().endObject().close()
    }

    private class Limited(stream: InputStream) : FilterInputStream(stream) {
        private var left = MAX_BYTES
        private fun used(n: Int): Int {
            if (n > 0) left -= n
            if (left < 0) throw IOException("too large")
            return n
        }
        override fun read(): Int = super.read().also { if (it >= 0) used(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = used(super.read(b,off,len))
    }
    private fun JsonReader.empty() = (peek() == JsonToken.NULL).also { if (it) nextNull() }
    private fun JsonReader.double() = if (empty()) null else nextDouble().takeIf { it.isFinite() }
    private fun JsonReader.long() = if (empty()) null else nextLong()
    private fun JsonReader.int() = if (empty()) null else nextInt()
    private fun JsonReader.text() = if (empty()) null else nextString()

    // The file may come from anywhere. Every row is checked; a damaged file is refused as a whole.
    fun read(source: InputStream, now: Long): BackupFile = try {
        parse(JsonReader(Limited(GZIPInputStream(source)).reader(Charsets.UTF_8)),now)
    } catch (e: BackupProblem) { throw e }
    catch (e: IOException) { throw BackupProblem(BROKEN_FILE) }
    catch (e: IllegalStateException) { throw BackupProblem(BROKEN_FILE) }
    catch (e: IllegalArgumentException) { throw BackupProblem(BROKEN_FILE) }

    private fun parse(r: JsonReader, now: Long): BackupFile {
        var format: String? = null
        var version = 0
        var brand = ""
        var model = ""
        var design: Int? = null
        val names = linkedMapOf<String,Taught>()
        val sessions = ArrayList<Session>()
        val points = ArrayList<Point>()
        r.beginObject()
        while (r.hasNext()) when (r.nextName()) {
            "format" -> format = r.text()
            "version" -> {
                version = r.nextInt()
                if (format == FORMAT && version > FORMAT_VERSION)
                    throw BackupProblem(tr(R.string.backup_newer))
            }
            "brand" -> brand = r.text().orEmpty().take(40)
            "model" -> model = r.text().orEmpty().take(60)
            "design" -> design = r.int()?.takeIf { it in designRange }
            "names" -> {
                r.beginArray()
                while (r.hasNext()) {
                    r.beginArray()
                    val key = r.nextString(); val name = cleanName(r.nextString()); val at = r.nextLong()
                    r.endArray()
                    if (key.length <= 200 && names.size < 200) names[key] = Taught(name,at)
                }
                r.endArray()
            }
            "sessions" -> {
                r.beginArray()
                while (r.hasNext()) {
                    if (sessions.size >= MAX_SESSIONS) throw BackupProblem(BROKEN_FILE)
                    session(r).takeIf { valid(it,now) }?.let(sessions::add)
                }
                r.endArray()
            }
            "points" -> {
                r.beginArray()
                while (r.hasNext()) {
                    if (points.size >= MAX_POINTS) throw BackupProblem(BROKEN_FILE)
                    r.beginArray()
                    val p = Point(r.nextLong(),r.nextInt(),r.double(),r.double(),r.int(),r.nextInt(),r.int(),r.long(),
                        if (r.hasNext()) r.int()?.let { it == 1 } else null)
                    while (r.hasNext()) r.skipValue()
                    r.endArray()
                    if (valid(p,now)) points.add(p)
                }
                r.endArray()
            }
            else -> r.skipValue()
        }
        r.endObject()
        if (format != FORMAT || version < 1) throw BackupProblem(BROKEN_FILE)
        return BackupFile(brand,model,design,names,sessions,points)
    }
    private fun session(r: JsonReader): Session {
        val n = HashMap<String,Double?>()
        val l = HashMap<String,Long?>()
        val b = HashMap<String,Boolean>()
        var mode = Mode.UNKNOWN
        var basis = Basis.NONE
        var signals: String? = null
        r.beginObject()
        while (r.hasNext()) when (val key = r.nextName()) {
            "start","kind","initial","initialCount","last","mono","level","counter","span","screenTime",
            "covered","verified","countChanges" -> l[key] = r.long()
            "lastMa","maxTemp","netIntegral","evidenceWatts","peakW","capacity" -> n[key] = r.double()
            "screen","counterOk","interrupted","notified" -> b[key] = r.nextBoolean()
            "mode" -> mode = r.text().let { v -> Mode.entries.firstOrNull { it.name == v } } ?: Mode.UNKNOWN
            "basis" -> basis = r.text().let { v -> Basis.entries.firstOrNull { it.name == v } } ?: Basis.NONE
            "signals" -> signals = r.text()?.let { SignalSpans.encode(SignalSpans.decode(it.take(20_000))) }
            else -> r.skipValue()
        }
        r.endObject()
        fun need(key: String) = l[key] ?: throw BackupProblem(BROKEN_FILE)
        fun small(key: String) = need(key).coerceIn(-1L,1_000_000L).toInt()
        return Session(need("start"),small("kind"),small("initial"),l["initialCount"],need("last"),l["mono"] ?: 0,
            small("level"),l["counter"],n["lastMa"],b["screen"] == true,n["maxTemp"],need("span"),l["screenTime"] ?: 0,
            n["netIntegral"] ?: 0.0,l["covered"] ?: 0,l["verified"] ?: 0,b["counterOk"] == true,
            small("countChanges"),mode,basis,n["evidenceWatts"],n["peakW"],true,b["interrupted"] == true,
            n["capacity"],b["notified"] == true,signals)
    }
    private fun valid(s: Session, now: Long) = s.start in EARLIEST..now && s.last in s.start..now &&
        s.kind in 0..2 && s.initial in 0..100 && s.level in 0..100 && s.span in 0..(400 * DAY_MS) &&
        s.screenTime in 0..s.span && s.covered in 0..s.span && s.verified in 0..s.span &&
        (s.peakW ?: 1.0) in 0.0..400.0 && (s.estimatedCapacity ?: 1000.0) in 100.0..40_000.0
    private fun valid(p: Point, now: Long) = p.time in EARLIEST..now && p.level in 0..100 && p.plugged in 0..15 &&
        (p.temp ?: 0.0) in -60.0..150.0 && kotlin.math.abs(p.ma ?: 0.0) <= 40_000
}

// This phone's own records always win. A stretch of time it already covers takes nothing from
// the file, so two phones can never be mixed within one curve or one day's total.
internal fun newRecords(file: BackupFile, same: Boolean, local: List<Session>, now: Long): BackupFile {
    val taken = ArrayList<LongArray>()
    for (s in local.sortedBy { it.start }) {
        val end = if (s.closed) s.last else maxOf(s.last,now)
        val before = taken.lastOrNull()
        if (before != null && s.start <= before[1]) before[1] = maxOf(before[1],end) else taken.add(longArrayOf(s.start,end))
    }
    // Is any covered stretch open to both sides of from..until? The stretches are sorted and disjoint.
    fun covered(from: Long, until: Long): Boolean {
        var low = 0
        var high = taken.size
        while (low < high) { val mid = (low + high) / 2; if (taken[mid][0] < until) low = mid + 1 else high = mid }
        return low > 0 && taken[low-1][1] > from
    }
    val known = local.mapTo(HashSet()) { it.start }
    // Keep another phone's samples further away than daily use is ever added up across.
    val margin = if (same) 1L else USAGE_LIMIT + 1
    return file.copy(sessions = file.sessions.filter { it.start !in known && !covered(it.start,it.last) }
        .map { if (same) it else it.copy(peakW = null,estimatedCapacity = null) },
        points = file.points.filter { it.time >= now - 30 * DAY_MS && !covered(it.time-margin,it.time+margin) })
}

internal data class BackupState(val busy: String? = null, val message: String? = null, val failed: Boolean = false,
    val pending: BackupFile? = null)

// Lives with the app, so leaving the page or turning the phone does not stop it half way.
class BackupDesk(private val app: VoltApp, private val scope: CoroutineScope) {
    internal val state = MutableStateFlow(BackupState())
    // Counts finished imports. Pages that keep running totals start over when it changes.
    val imports = MutableStateFlow(0)

    private fun work(label: String, problem: String, block: suspend () -> BackupState): Job? {
        if (state.value.busy != null) return null
        state.value = BackupState(busy = label)
        return scope.launch {
            state.value = try { withContext(Dispatchers.IO) { block() } }
            catch (e: CancellationException) { throw e }
            catch (e: BackupProblem) { BackupState(message = e.message,failed = true) }
            catch (e: Exception) {
                Log.w("Voltrise","backup",e)
                BackupState(message = problem,failed = true)
            } catch (e: OutOfMemoryError) { BackupState(message = problem,failed = true) }
        }
    }

    internal suspend fun store(out: OutputStream, now: Long): Int {
        val sessions = app.dao.allSessions().map { if (it.closed) it else it.finish(true) }
        val file = BackupFile(Build.MANUFACTURER,Build.MODEL,app.design.value.takeIf { it.manual }?.mah,
            BrandCharging.learned,sessions,emptyList())
        BackupFormat.write(out,app.versionLabel(),now,file) { add ->
            var from = now - 31 * DAY_MS
            while (from <= now) {
                add(app.dao.readings(from,minOf(from + DAY_MS - 1,now)))
                from += DAY_MS
            }
        }
        return file.charges
    }
    // Written and read back on the phone first. Only a file that opens is handed over.
    fun save(target: Uri) = work(tr(R.string.backup_exporting),tr(R.string.backup_export_failed)) {
        val draft = File.createTempFile("records",null,app.cacheDir)
        try {
            val now = System.currentTimeMillis()
            val count = draft.outputStream().buffered().use { store(it,now) }
            draft.inputStream().buffered().use { BackupFormat.read(it,System.currentTimeMillis()) }
            val out = app.contentResolver.openOutputStream(target,"wt") ?: throw IOException("no stream")
            out.use { o -> draft.inputStream().use { it.copyTo(o) } }
            BackupState(message = tr(R.string.backup_exported,count))
        } finally { draft.delete() }
    }
    fun open(source: Uri) = work(tr(R.string.backup_reading),BROKEN_FILE) {
        val file = (app.contentResolver.openInputStream(source) ?: throw IOException("no stream"))
            .buffered().use { BackupFormat.read(it,System.currentTimeMillis()) }
        if (file.sessions.isEmpty() && file.points.isEmpty()) throw BackupProblem(tr(R.string.backup_empty))
        BackupState(pending = file)
    }
    fun cancel() = state.update { it.copy(pending = null) }

    // All or nothing: one transaction, and rows that already exist are never replaced.
    fun add(same: Boolean): Job? {
        val file = state.value.pending ?: return null
        return work(tr(R.string.backup_importing),tr(R.string.backup_import_failed)) { merge(file,same) }
    }
    internal suspend fun merge(file: BackupFile, same: Boolean): BackupState {
        var charges = 0
        var rows = 0
        app.db.withTransaction {
            val fresh = newRecords(file,same,app.dao.allSessions(),System.currentTimeMillis())
            val added = app.dao.addSessions(fresh.sessions)
            charges = fresh.sessions.filterIndexed { i,s -> added[i] != -1L && s.kind != 0 }.size
            rows = added.count { it != -1L }
            fresh.points.chunked(2000).forEach { part -> rows += app.dao.addSamples(part).count { it != -1L } }
        }
        withContext(Dispatchers.Main) {
            if (file.brand.equals(Build.MANUFACTURER,true)) app.adoptNames(file.names)
            if (same && file.design != null && !app.design.value.manual) app.setDesign(file.design)
            if (rows > 0) imports.update { it + 1 }
        }
        return BackupState(message = when {
            rows == 0 -> tr(R.string.backup_nothing_new)
            charges == 0 -> tr(R.string.backup_curves_added)
            else -> tr(R.string.backup_imported,charges)
        })
    }
}
