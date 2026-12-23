package dev.voltlog.s25

import android.app.Service
import android.content.*
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs
import kotlin.math.max

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            val app = context.applicationContext as VoltApp
            app.syncRecovery()
            app.restoreRecorder()
        }
    }
}

// Time to the next reading. While charging, the lock screen shows the power, so it is read more
// often than on battery, where every reading costs a little.
internal fun readPause(popup: Boolean, awake: Boolean, charging: Boolean) =
    if (popup) 1000L else if (awake) SETTLE_MS else if (charging) 15_000L else 60_000L

class CollectorService : Service() {
    companion object {
        const val STOP = "dev.voltlog.s25.STOP"
        const val PRIVATE_CHANNEL = "dev.voltlog.s25.PRIVATE_CHANNEL"
    }
    private val app by lazy { application as VoltApp }
    private val probe by lazy { Probe(this) }
    private val notices by lazy { Notices(this) }
    private val powerManager by lazy { requireNotNull(getSystemService(PowerManager::class.java)) }
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private data class Signal(val battery: Intent? = null, val finish: Boolean = false, val force: Boolean = false)
    private val queue = Channel<Signal>(Channel.UNLIMITED)
    private var active: Session? = null
    private var resumed = false
    private val boot by lazy { app.bootNumber() }
    private var alerts = AlertState()
    private var lastConfig: Config? = null
    private var percentTracker = PercentTracker()
    private var learner = ReadingRecognizer()
    private var lastWrite = -60000L
    private var lastTrim = -86400000L
    private var lastDump = -60000L
    private var lastHealth = -900000L
    private var systemHealth: Int? = null
    private var lastTimeQuery = -60000L
    private var systemTime: Long? = null
    private var forecast = PowerForecast()
    private var lastCapacity: Double? = null
    private val brand = android.os.Build.MANUFACTURER
    private var tracker = SignalTracker(brand)
    private var draining = Steady(false)
    private var slowNow = Steady(false)
    private var status = Steady(Power.UNKNOWN)
    private val popup = PlugPopup()
    private val keyguard by lazy { getSystemService(android.app.KeyguardManager::class.java) }
    private var language = ""
    private var connectedAt = -1L
    private var lastFields = emptyList<String?>()
    private var registered = false
    private var lastEvent = -10000L
    private var source = -1
    private var lastPercent = -1
    private var lastStatus = -1
    private var lastTemperature = -999
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, i: Intent) {
            if (i.action == Intent.ACTION_BATTERY_CHANGED) {
                val now = SystemClock.elapsedRealtime()
                val plug = i.getIntExtra("plugged",0)
                val pct = wholePercent(i.getIntExtra("level",-1),i.getIntExtra("scale",100)) ?: return
                val status = i.getIntExtra("status",0)
                val heat = i.getIntExtra("temperature",0) / 10
                val threshold = app.config.value.heat
                // The charger type settles within the first second or two. Do not throttle that.
                @Suppress("DEPRECATION")
                val fields = listOf("charger_type","hv_charger","online").map { i.extras?.get(it)?.toString() }
                val critical = plug != source || fields != lastFields || lastPercent != pct || lastStatus != status ||
                    (heat >= threshold) != (lastTemperature >= threshold) ||
                    (heat < threshold - 2) != (lastTemperature < threshold - 2)
                val learning = app.live.value?.session?.locked == false && plug != 0
                val minDelay = if (learning) 1500 else if (powerManager.isInteractive) 3000 else 30000
                if (critical || now - lastEvent >= minDelay) {
                    source = plug; lastPercent = pct; lastStatus = status; lastTemperature = heat
                    lastEvent = now
                    lastFields = fields
                    queue.trySend(Signal(Intent(i),force = critical))
                }
            } else queue.trySend(Signal(force = true))
        }
    }
    private fun beginForeground(): Boolean = try {
        notices.start()
        true
    } catch (_: RuntimeException) {
        app.issue.value = tr(R.string.blocked)
        stopSelf()
        false
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val now = newConfig.locales.toLanguageTags()
        if (now != language && app.running.value) notices.rename(app.live.value)
        language = now
    }
    override fun onCreate() {
        super.onCreate()
        app.recorderStart.clear()
        if (!app.enabled) {
            // Switched off while this was starting. The system still expects the promised
            // notification once, and stops the app with an error without it.
            runCatching { notices.start() }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (!beginForeground()) return
        app.syncRecovery()
        app.running.value = true
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED)
        registered = true
        io.launch {
            runCatching {
                active = app.dao.open()?.restoreCounters()?.let {
                    if (app.calibration.value.relative) it.copy(counterOk=false) else it
                }
                tracker = SignalTracker(brand,active?.spans?.lastOrNull()?.signal)
                resumed = active != null
                learner = ReadingRecognizer(app.calibration.value)
                alerts = AlertState(active?.notified ?: false, app.prefs.getBoolean("alertHot",false))
            }.onFailure { 
                Log.w("Voltrise","restore",it)
                app.issue.value = tr(R.string.restore_failed)
            }
            queue.trySend(Signal())
            while (isActive) {
                val wait = readPause(popup.busy,powerManager.isInteractive || tracker.pending,
                    active?.kind != 0 && (active?.locked == false || app.config.value.lockBar))
                val signal = withTimeoutOrNull(wait) { queue.receive() } ?: Signal()
                if (signal.finish) {
                    if (app.enabled) continue
                    runCatching {
                        active?.let { app.dao.store(it.finish(true)) }
                    }
                    active = null
                    resumed = false
                    val stopped = withContext(Dispatchers.Main) {
                        if (app.enabled) false else {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                            true
                        }
                    }
                    if (stopped) break
                    continue
                }
                try {
                    if (!app.enabled) continue
                    val raw = probe.read(signal.battery) ?: continue
                    tick(raw,signal.force)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    Log.w("Voltrise","reading",e)
                    app.issue.value = tr(R.string.read_failed)
                    delay(1500)
                }
            }
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP || !app.enabled) {
            app.enabled = false
            if (registered) queue.trySend(Signal(finish = true)) else stopSelf()
            return START_NOT_STICKY
        }
        if (!registered) return START_NOT_STICKY
        if (intent?.action == PRIVATE_CHANNEL) {
            if (!beginForeground()) return START_NOT_STICKY
            app.live.value?.let(notices::update)
        }
        return START_STICKY
    }
    override fun onDestroy() {
        if (registered) unregisterReceiver(receiver)
        io.cancel()
        notices.cancel(Notices.BAR)
        app.running.value = false
        app.live.value = null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun tick(input: Raw, force: Boolean) {
        val c = app.config.value
        val design = app.design.value
        if (learner.state != app.calibration.value) learner = ReadingRecognizer(app.calibration.value)
        val before = learner.state
        val result = learner.update(Reading(input.mono,input.level,input.current,input.originalCounter,
            input.originalVoltage,input.kind != 0,input.status == android.os.BatteryManager.BATTERY_STATUS_FULL,
            design.mah),c.scale,c.direction)
        val cal = result.profile
        app.learn(cal)
        val raw = input.copy(counter=result.uah,mv=result.mv,counterUnit=cal.unit)
        val ma = result.ma
        val watts = result.watts
        val screen = powerManager.isInteractive
        val prev = active
        val gap = if (prev == null) 0 else raw.mono - prev.mono
        val broken = prev != null && (gap < 0 || abs((raw.time - prev.last) - gap) > 120000 ||
            (resumed && (gap > 180000 || prev.kind != raw.kind)))
        val new = prev == null || broken || prev.kind != raw.kind
        val sessionId = if (new) raw.time else prev!!.start
        val bridge = app.bridge
        bridge.currentSession = sessionId
        val dump = bridge.dump.value?.takeIf { it.session == sessionId && bridge.state.value.ready }
        if (bridge.state.value.ready) {
            val detecting = raw.kind != 0 && (new || prev.span < LOCK_MS)
            val delay = if (detecting) 30000L else 900000L
            if (new || raw.mono - lastDump >= delay || (dump == null && raw.mono - lastDump > 5000)) {
                lastDump = raw.mono
                bridge.refreshDump(sessionId)
            }
            bridge.refreshUsage()
        }
        val fields = raw.extras + dump?.fields.orEmpty().mapKeys { "dump/${it.key}" }
        val evidence = if (raw.kind == 0) Evidence() else Charger.detect(raw.kind == 2,raw.limit,
            dump?.limit, watts?.takeIf { raw.direction > 0 && !result.averaged }, fields, c.rules, brand)
        val p = Point(raw.time,raw.level,ma,raw.temp,raw.mv,raw.plugged,raw.current,raw.counter,screen)
        if (new) tracker = SignalTracker(brand)
        val signal = tracker.observe(raw.mono,ChargerSignal.of(raw.plugged,raw.extras))
        val m = Measure(p,raw.mono,screen,evidence,cal.trusted(c),raw.kind,signal,cal.grain)
        var finished: Session? = null
        if (prev != null && new) finished = if (broken) prev.finish(true)
            else prev.advance(m,boundary = true).finish(false,design)
        var s = if (new) Session.start(m) else prev!!.advance(m)
        if (raw.kind != 0 && (new || s.evidence != prev?.evidence || signal != prev?.spans?.lastOrNull()?.signal)) {
            app.peak.value = "${modeTitle(s)}  ·  ${s.basis.label}\n" + raw.report() +
                if (dump != null) "\n\ndumpsys battery\n${dump.text}" else ""
        }
        val calibrationChanged = before.inferred != cal.inferred || before.factor != cal.factor ||
            before.polarity(c) != cal.polarity(c) || before.unit != cal.unit || lastConfig?.scale != c.scale || lastConfig?.direction != c.direction
        if (raw.mono - lastHealth >= 900000 || new) {
            lastHealth = raw.mono
            systemHealth = probe.health()
        }
        val soh = systemHealth ?: dump?.soh
        val origin = when {
            systemHealth != null -> tr(R.string.soh_system)
            dump?.soh != null -> tr(R.string.soh_adb)
            else -> null
        }
        if (new || force || raw.mono - lastTimeQuery >= (if (app.live.value?.remainingMs == null) 3000 else 30000)) {
            systemTime = if (raw.direction == 1) probe.fullTime() else null
            lastTimeQuery = raw.mono
        }
        val stats = app.capacity.value
        // Never carry the old timeline or fractional anchor across a capacity change.
        val cap = stats.takeIf { it.design == design }?.fullMah(soh)
        if (new || calibrationChanged || cap != lastCapacity) {
            percentTracker = PercentTracker()
            forecast = PowerForecast()
            lastCapacity = cap
        }
        val systemMs = systemTime?.minus(raw.mono - lastTimeQuery)?.takeIf { it > 0 }
        val timing = forecast.update(raw.mono, raw.kind != 0, raw.direction > 0, raw.level,
            c.limit.takeIf { c.fullAlert }, ma ?: result.averageMa, cap, systemMs)
        val eta = when {
            raw.status == android.os.BatteryManager.BATTERY_STATUS_FULL -> Eta.FULL
            timing.slow -> Eta.SLOW
            raw.kind != 0 && raw.direction == 0 -> Eta.PAUSED
            timing.weak -> Eta.WEAK
            timing.remaining == null -> Eta.UNKNOWN
            else -> Eta.LEFT
        }
        if (new || (lastConfig != null && lastConfig?.limit != c.limit)) alerts = alerts.copy(reached = false)
        val next = alerts.next(c,raw.kind != 0,raw.level,raw.temp)
        if (next.reached && !alerts.reached) {
            notices.alert("level",tr(R.string.alert_level,raw.level))
        }
        if (!next.reached && (alerts.reached || new)) notices.cancel(102)
        if (next.hot && !alerts.hot) notices.alert("heat",tr(R.string.alert_heat,raw.temp?.f()))
        if (next.hot != alerts.hot) {
            app.prefs.edit().putBoolean("alertHot",next.hot).apply()
            if (!next.hot) notices.cancel(103)
        }
        val changed = next != alerts || s.mode != prev?.mode || s.locked != prev.locked ||
            signal != prev.spans.lastOrNull()?.signal
        s = s.copy(notified = next.reached)
        if (new || force || changed || raw.mono - lastWrite >= (if (screen) 15000 else 60000)) {
            // Session.last and Session.mono are committed together with the last sample.
            // Long waits during the lifetime of this service do not constitute an exit.
            val interruption = if (resumed && prev != null) app.findGap(prev,raw,boot) else null
            val trim = raw.mono - lastTrim >= 86400000L
            app.db.withTransaction {
                finished?.let { app.dao.store(it) }
                app.dao.store(s)
                app.dao.sample(p)
                if (trim) {
                    app.dao.clean(raw.time - 30 * 86400000L)
                    lastTrim = raw.mono
                }
            }
            if (lastWrite < 0) {
                app.prefs.edit().putInt("recordingBoot",boot ?: -1).apply()
            }
            if (trim) app.recordingHistory.prune(raw.time)
            interruption?.let(app.recordingHistory::record)
            lastWrite = raw.mono
        }
        alerts = next
        lastConfig = c
        active = s
        resumed = false
        val charge = percentTracker.update(raw.level,raw.mono,s.start,raw.counter,
            ma?.takeIf { cal.trusted(c) },cap,raw.reportedLevel,raw.reportedScale,
            raw.status == android.os.BatteryManager.BATTERY_STATUS_FULL,design,cal.unit == CounterUnit.MILLI,cal.grain)
        // Also true when the service restarts in the middle of a charge.
        val fresh = new || connectedAt < 0
        if (fresh) connectedAt = raw.mono
        // Right after plugging in, the current may still point the wrong way. Start from the
        // connection itself, then follow the measured direction once it has held.
        val out = if (fresh) raw.kind == 0 else raw.kind == 0 || timing.slow || (watts ?: 0.0) < 0
        val isDraining = draining.update(raw.mono,out,fresh)
        val isSlow = slowNow.update(raw.mono,timing.slow,fresh || timing.slow)
        val label = status.update(raw.mono,raw.power,fresh || raw.mono - connectedAt < 10000)
        val l = Live(raw,s,ma,watts,eta,soh,origin,cal,screen,charge,timing.remaining,timing.target,
            isSlow && isDraining,isDraining,label,result.averageMs)
        app.live.value = l
        app.issue.value = null
        notices.update(l)
        app.widgets.follow(l,screen)
        val locked = keyguard?.isKeyguardLocked == true
        if (c.lockBar && raw.kind != 0 && (locked || !screen)) notices.bar(l) else notices.hideBar()
        // Only a cable that went in while recording. A restart in the middle of a charge is no news.
        val connected = c.plugAlert && new && !broken && prev != null && raw.kind != 0
        when (popup.next(raw.mono,raw.kind != 0,connected,signal?.let { modeTitle(s) },(watts ?: 0.0) > 0,
            screen && !locked)) {
            PlugPopup.Step.SHOW -> notices.plugged(l,popup.left(raw.mono),true)
            PlugPopup.Step.REFRESH -> notices.plugged(l,popup.left(raw.mono),false)
            PlugPopup.Step.CLEAR -> notices.cancel(Notices.PLUG)
            PlugPopup.Step.NONE -> {}
        }
    }
}
