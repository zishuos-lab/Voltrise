package dev.voltlog.s25

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color


class Notices(private val service: Service) {
    private val manager = requireNotNull(service.getSystemService(NotificationManager::class.java))
    private val open = PendingIntent.getActivity(service,0,
        Intent(service,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun base(channel: String) = Notification.Builder(service,channel)
        .setSmallIcon(R.drawable.ic_stat).setContentIntent(open).setShowWhen(false)
        .setColor(Color.rgb(20,163,184)).setVisibility(Notification.VISIBILITY_PUBLIC)

    // Android tints the small icon itself, the large one keeps its colour.
    private fun Notification.Builder.setSpeed(l: Live, large: Boolean = true) = apply {
        val icon = l.speed?.let { SPEED_ICON[it] } ?: return@apply
        setSmallIcon(icon)
        if (large) setLargeIcon(android.graphics.drawable.Icon.createWithResource(service,icon))
    }

    private val prefs = (service.application as VoltApp).prefs
    @Volatile private var channel = "live"
    @Volatile private var retireOld = false
    @Volatile private var shown: String? = null

    private fun retireOldChannel() {
        if (!retireOld) return
        // A real system may dispatch startForeground asynchronously. Wait until
        // the new notification is visible to NotificationManager before deletion.
        runCatching {
            if (manager.activeNotifications.any { it.id == 101 && it.notification.channelId == "live_secret" }) {
                if (manager.getNotificationChannel("live") != null) manager.deleteNotificationChannel("live")
                retireOld = false
            }
        }
    }

    private fun ongoing(title: String): Notification {
        val stop = PendingIntent.getService(service,1,
            Intent(service,CollectorService::class.java).setAction(CollectorService.STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return base(channel).setVisibility(Notification.VISIBILITY_SECRET).setOngoing(true).setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(Notification.CATEGORY_SERVICE).setContentTitle(title)
            .addAction(Notification.Action.Builder(null, tr(R.string.recording_stop), stop).build()).build()
    }
    private fun channels(next: String) {
        manager.createNotificationChannels(listOf(
            // The phone already makes its own sound when a charger is connected.
            NotificationChannel("plug",tr(R.string.channel_plug),NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null,null)
                enableVibration(false)
                setShowBadge(false)
            },
            // Quiet, so that it never lights up the screen by itself.
            NotificationChannel("bar",tr(R.string.channel_bar),NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
            NotificationChannel(next,tr(R.string.channel_live),NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            },
            NotificationChannel("level",tr(R.string.channel_level),NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel("heat",tr(R.string.channel_heat),NotificationManager.IMPORTANCE_HIGH)))
    }
    // The system keeps the names of the channels until they are given again.
    fun rename(l: Live?) {
        channels(channel)
        updateChannel(service)
        shown = null
        barText = barText?.let { "" }
        l?.let(::update)
    }
    fun start() {
        val next = if (prefs.getBoolean("privateLive",false)) "live_secret" else "live"
        channels(next)
        channel = next
        manager.deleteNotificationChannel("lock") // only in 1.10.0
        manager.cancel(BAR)
        retireOld = next != "live"
        shown = null
        service.startForeground(101,ongoing(tr(R.string.reading_level)),ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        retireOldChannel()
    }
    fun update(l: Live) {
        // Readings come every few seconds, the words change far less often.
        val text = numbers("${l.raw.level}% · ${l.noticeText}")
        if (text != shown) {
            manager.notify(101,ongoing(text))
            shown = text
        }
        retireOldChannel()
    }
    fun alert(channel: String, message: String) {
        manager.notify(if (channel == "heat") 103 else 102,base(channel).setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER).setContentTitle(message)
            .setContentText(if (channel == "heat") tr(R.string.alert_heat_text) else tr(R.string.alert_level_text)).build())
    }
    // Pops up once, then only the numbers change. The system takes it away after [left] ms.
    fun plugged(l: Live, left: Long, first: Boolean) {
        val text = numbers(l.plugText)
        val key = "$text ${l.speed}"
        if (!first && (key == plugText || manager.activeNotifications.none { it.id == PLUG })) return
        plugText = key
        manager.notify(PLUG,base("plug").setVisibility(Notification.VISIBILITY_SECRET).setOnlyAlertOnce(true)
            .setSpeed(l)
            .setAutoCancel(true).setTimeoutAfter(left).setCategory(Notification.CATEGORY_STATUS)
            .setContentTitle(numbers(modeTitle(l.session))).setContentText(text).build())
    }
    private var plugText: String? = null
    // Only while the lock screen is there. The system removes it if the readings ever stop.
    fun bar(l: Live) {
        val text = "${modeTitle(l.session)} ${l.barText} ${l.flow > 0} ${l.speed}"
        if (text == barText && l.raw.mono - barAt in 0 until 120_000) return
        barText = text
        barAt = l.raw.mono
        val view = chargeBar(service,l)
        manager.notify(BAR,base("bar").setSpeed(l,false).setOngoing(true).setOnlyAlertOnce(true).setTimeoutAfter(300_000)
            .setCategory(Notification.CATEGORY_STATUS).setGroup("bar").setSubText(numbers(modeTitle(l.session)))
            .setContentTitle(l.barText).setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(view).setCustomBigContentView(view).build())
    }
    fun hideBar() {
        if (barText == null) return
        barText = null
        manager.cancel(BAR)
    }
    private var barText: String? = null
    private var barAt = 0L
    companion object {
        const val PLUG = 104
        const val BAR = 105
        const val UPDATE = 106
    }
    fun cancel(id: Int) = manager.cancel(id)
}
