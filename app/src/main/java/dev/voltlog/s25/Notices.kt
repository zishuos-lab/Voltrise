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
        shown = null
        l?.let(::update)
    }
    fun start() {
        val next = if (prefs.getBoolean("privateLive",false)) "live_secret" else "live"
        channels(next)
        channel = next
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
    fun cancel(id: Int) = manager.cancel(id)
}
