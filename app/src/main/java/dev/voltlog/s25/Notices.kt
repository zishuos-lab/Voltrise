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
            .addAction(Notification.Action.Builder(null, "停止记录", stop).build()).build()
    }
    fun start() {
        val next = if (prefs.getBoolean("privateLive",false)) "live_secret" else "live"
        manager.createNotificationChannels(listOf(
            NotificationChannel(next,"实时监测",NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            },
            NotificationChannel("level","充电到达提醒",NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel("heat","电池温度提醒",NotificationManager.IMPORTANCE_HIGH)))
        channel = next
        retireOld = next != "live"
        shown = null
        service.startForeground(101,ongoing("正在读取电量…"),ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        retireOldChannel()
    }
    fun update(l: Live) {
        // Readings come every few seconds, the words change far less often.
        val text = "${l.raw.level}% · ${l.noticeText}"
        if (text != shown) {
            manager.notify(101,ongoing(text))
            shown = text
        }
        retireOldChannel()
    }
    fun alert(channel: String, message: String) {
        manager.notify(if (channel == "heat") 103 else 102,base(channel).setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER).setContentTitle(message)
            .setContentText(if (channel == "heat") "电池温度已达到设定值" else "已到目标电量，可以拔线了").build())
    }
    fun cancel(id: Int) = manager.cancel(id)
}
