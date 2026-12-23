package dev.voltlog.s25

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlin.math.abs
import kotlin.math.max

@Entity(tableName = "samples")
data class Point(
    @PrimaryKey val time: Long, val level: Int, val ma: Double?, val temp: Double?,
    val mv: Int?, val plugged: Int, val raw: Int?, val counter: Long?,
    val screen: Boolean? = null // null: recorded before 1.8.0
)
data class Measure(
    val point: Point, val mono: Long, val screen: Boolean, val evidence: Evidence,
    val trusted: Boolean, val kind: Int, // 0 unplugged, 1 wired, 2 wireless
    val signal: ChargerSignal? = null, // only after it has settled
    val grain: Long = 0
)
@Entity(tableName = "sessions", indices = [Index("closed")])
data class Session(
    @PrimaryKey val start: Long, val kind: Int, val initial: Int, val initialCount: Long?,
    val last: Long, val mono: Long, val level: Int, val counter: Long?, val lastMa: Double?,
    val screen: Boolean, val maxTemp: Double?, val span: Long = 0, val screenTime: Long = 0,
    val netIntegral: Double = 0.0, val covered: Long = 0, val verified: Long = 0,
    val counterOk: Boolean = true, val countChanges: Int = 0,
    val mode: Mode = Mode.UNKNOWN, val basis: Basis = Basis.NONE, val evidenceWatts: Double? = null,
    val peakW: Double? = null, val closed: Boolean = false, val interrupted: Boolean = false,
    val estimatedCapacity: Double? = null, val notified: Boolean = false,
    // Charger fields over time, see SignalSpans. null: recorded before 1.3.1. Empty: not identified.
    val signals: String? = null
) {
    val spans: List<SignalSpan> get() = SignalSpans.decode(signals)
    // Set on display copies only, when the newest part has no settled charger type yet.
    @Ignore var detecting: Boolean = false
    val evidence: Evidence get() = Evidence(mode, basis, evidenceWatts)
    val locked: Boolean get() = kind != 0 && span >= LOCK_MS && basis != Basis.NONE
    val byCounter: Boolean get() = counterOk && initialCount != null && counter != null && countChanges > 0
    val net: Double? get() = when {
        byCounter -> (counter!! - initialCount!!) / 1000.0
        covered > 0 && covered >= span * 0.85 -> netIntegral
        else -> null
    }
    // A 1.6.0 open row may hold mAh at both ends. Normalize only on restore,
    // before even the first boundary sample, never rewrite closed history.
    fun restoreCounters(): Session {
        val first = normalizeCounter(initialCount,initial)
        val latest = normalizeCounter(counter,level)
        if (first?.wasMah != true && latest?.wasMah != true) return this
        // Mixed units or a missing endpoint cannot establish a trustworthy delta.
        return copy(initialCount = first?.uah, counter = latest?.uah,
            counterOk = counterOk && first?.wasMah == true && latest?.wasMah == true)
    }
    fun advance(m: Measure, boundary: Boolean = false): Session {
        val p = m.point
        val dt = (m.mono - mono).coerceAtLeast(0)
        val age = span + dt
        val ev = if (boundary || kind == 0) evidence else Charger.best(evidence, m.evidence, age)
        val nextMa = if (boundary) lastMa else p.ma
        val usable = lastMa != null && nextMa != null && dt <= 180000
        val charge = if (usable) (nextMa!! + lastMa!!) * 0.5 * dt / 3600000 else 0.0
        val dc = if (counter != null && p.counter != null) p.counter - counter else null
        val stable = dc != null && abs(dc) <= maxOf(60_000.0,m.grain * 1.25) + dt * 4.5
        val watts = if (boundary) null else power(p.ma, p.mv)
        return copy(last = p.time, mono = m.mono, level = p.level, counter = p.counter, lastMa = nextMa,
            screen = m.screen, maxTemp = listOfNotNull(maxTemp,p.temp).maxOrNull(),
            span = age, screenTime = screenTime + if (screen) dt else 0,
            netIntegral = netIntegral + charge, covered = covered + if (usable) dt else 0,
            verified = verified + if (usable && m.trusted) dt else 0,
            counterOk = counterOk && stable, countChanges = countChanges + if (stable && dc != 0L) 1 else 0,
            mode = ev.mode, basis = ev.basis, evidenceWatts = ev.watts,
            peakW = listOfNotNull(peakW, watts?.takeIf { it > 0 && kind != 0 }).maxOrNull(),
            signals = if (kind == 0 || (boundary && signals == null)) signals
                else SignalSpans.advance(signals, if (boundary) null else m.signal, dt))
    }
    fun finish(broken: Boolean, design: DesignCapacity = DesignCapacity()): Session {
        val gain = level - initial
        val quality = if (byCounter) countChanges >= 4 else verified >= span * 0.90
        val capacity = if (!broken && kind != 0 && gain >= 20 && span >= 300000 && quality)
            net?.let { it * 100 / gain }?.takeIf {
                // Keep a possible split-cell reading for the warning and later re-evaluation.
                it in design.range || design.suspicious(it)
            } else null
        return copy(closed = true, interrupted = broken, estimatedCapacity = capacity)
    }
    companion object {
        fun start(m: Measure): Session {
            val p = m.point
            return Session(p.time, m.kind, p.level, p.counter, p.time, m.mono, p.level, p.counter,
                p.ma, m.screen, p.temp, counterOk = p.counter != null).advance(m)
        }
    }
}
fun power(ma: Double?, mv: Int?) = if (ma == null || mv == null) null else ma * mv / 1_000_000

data class Trend(val time: Long, val level: Double?, val ma: Double?, val temp: Double?)

@Dao
interface LogDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun store(session: Session)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun sample(point: Point)
    @Query("SELECT time,level,ma,temp,mv,plugged,raw,counter,screen FROM samples WHERE time BETWEEN :from AND :until ORDER BY time")
    suspend fun readings(from: Long, until: Long): List<Point>
    @Query("SELECT * FROM sessions WHERE closed=1 AND kind!=0 AND last>=:from ORDER BY start DESC")
    fun recentCharges(from: Long): Flow<List<Session>>
    @Query("SELECT time, level, plugged FROM samples WHERE time BETWEEN :from AND :until ORDER BY time")
    suspend fun levels(from: Long, until: Long): List<LevelPoint>
    @Query("SELECT * FROM sessions WHERE closed=0 ORDER BY start DESC LIMIT 1")
    suspend fun open(): Session?
    @Query("SELECT * FROM sessions WHERE closed=1 AND (:charges=0 OR kind!=0) ORDER BY start DESC LIMIT :count")
    fun sessions(charges: Boolean, count: Int): Flow<List<Session>>
    // Filter before limiting, so the newest outlier cannot displace a valid charge.
    @Query("""SELECT estimatedCapacity FROM sessions WHERE estimatedCapacity BETWEEN :low AND :high
        OR start = (SELECT start FROM sessions WHERE estimatedCapacity IS NOT NULL ORDER BY start DESC LIMIT 1)
        ORDER BY start DESC LIMIT 11""")
    fun capacityCandidates(low: Double, high: Double): Flow<List<Double>>
    @Query("SELECT * FROM sessions ORDER BY start") suspend fun allSessions(): List<Session>
    // For imports. A row that exists already is kept as it is, and reported as -1.
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addSessions(rows: List<Session>): List<Long>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addSamples(rows: List<Point>): List<Long>
    @Query("SELECT MAX(peakW) FROM sessions WHERE kind=1 AND closed=1 AND peakW>0")
    fun wiredPeak(): Flow<Double?>
    @Query("DELETE FROM samples WHERE time < :minTime")
    suspend fun clean(minTime: Long)
    @Query("""SELECT MIN(time) AS time, AVG(level) AS level, AVG(ma) AS ma, AVG([temp]) AS [temp]
        FROM samples WHERE time BETWEEN :from AND :until GROUP BY (time - :from) / :bucket ORDER BY MIN(time)""")
    suspend fun trends(from: Long, until: Long, bucket: Long): List<Trend>
}

@Database(entities = [Session::class, Point::class], version = 3, exportSchema = true)
abstract class LogDb : RoomDatabase() {
    abstract fun dao(): LogDao
    companion object {
        // Adds one empty column. Existing rows are not read, changed or copied.
        val ADD_SIGNALS = object : androidx.room.migration.Migration(1,2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN signals TEXT")
            }
        }
        val ADD_SCREEN = object : androidx.room.migration.Migration(2,3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE samples ADD COLUMN screen INTEGER")
            }
        }
    }
}
