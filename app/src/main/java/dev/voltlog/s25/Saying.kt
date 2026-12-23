package dev.voltlog.s25

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

// One plain sentence below the landscape. This phone is only ever compared with itself, and
// nothing is said until there is enough to compare with.
internal data class Saying(val text: String, val detail: String? = null, val warn: Boolean = false)

internal const val PAST_DAYS = 14
private const val ENOUGH_DAYS = 3
private const val HOUR = 3600_000L

internal data class Use(val used: Int, val covered: Long, val alwaysOff: Boolean)

// Percent used while unplugged, counted like the daily totals. Rows are sorted by time.
internal fun useBetween(rows: List<LevelPoint>, from: Long, until: Long): Use {
    var i = rows.binarySearchBy(from) { it.time }.let { if (it < 0) -it - 1 else it }
    if (i > 0) i--
    var used = 0
    var covered = 0L
    var off = true
    while (i < rows.lastIndex && rows[i].time < until) {
        val a = rows[i]
        val b = rows[++i]
        if (b.time - a.time > USAGE_LIMIT) continue
        covered += (minOf(b.time,until) - maxOf(a.time,from)).coerceAtLeast(0)
        if (a.plugged != 0 || b.plugged != 0) off = false
        else if (b.time in from..until && b.level < a.level) used += a.level - b.level
    }
    return Use(used,covered,off)
}
private fun median(v: List<Int>) = v.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2.0 }

internal fun usageSaying(rows: List<LevelPoint>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Saying? {
    val moment = Instant.ofEpochMilli(now).atZone(zone)
    val today = moment.toLocalDate()
    fun use(daysAgo: Long, from: LocalTime, until: LocalTime): Use? {
        val date = today.minusDays(daysAgo)
        val a = date.atTime(from).atZone(zone).toInstant().toEpochMilli()
        val b = date.atTime(until).atZone(zone).toInstant().toEpochMilli()
        return useBetween(rows,a,b).takeIf { b > a && it.covered >= (b - a) * .8 }
    }
    val midnight = LocalTime.MIDNIGHT
    if (moment.hour in 6..10) {
        val six = LocalTime.of(6,0)
        val night = use(0,midnight,six)?.takeIf { it.alwaysOff }
        val nights = (1L..PAST_DAYS).mapNotNull { use(it,midnight,six) }.filter { it.alwaysOff }
        if (night != null && nights.size >= ENOUGH_DAYS) {
            val usual = median(nights.map { it.used })
            if (night.used >= usual + 4 && night.used >= usual * 1.5) return Saying(
                "昨晚掉了 ${night.used}%，平时约 ${usual.f(0)}%",
                "半夜 0 点到 6 点没有插电，用掉了 ${night.used}%。之前 ${nights.size} 个没插电的晚上，一般用掉 ${usual.f(0)}%。\n\n" +
                    "可能有应用在后台忙，也可能是信号不好。Voltrise 只能看到总的耗电，看不出是哪个应用。",true)
        }
    }
    val clock = moment.toLocalTime()
    if (now - today.atStartOfDay(zone).toInstant().toEpochMilli() < 3 * HOUR) return null
    val current = use(0,midnight,clock) ?: return null
    val past = (1L..PAST_DAYS).mapNotNull { use(it,midnight,clock) }
    if (past.size < ENOUGH_DAYS) return null
    val usual = median(past.map { it.used })
    val detail = "今天到 ${stamp(now,"HH:mm")} 用掉了 ${current.used}%。之前 ${past.size} 天，到这个时间一般用掉 ${usual.f(0)}%。\n\n" +
        "只算没插电时用掉的电，中途充过电也不影响。记录不全的日子不参与比较。"
    return when {
        current.used >= usual + 8 && current.used >= usual * 1.3 -> Saying("今天用得比平时快",detail,true)
        current.used <= usual - 8 && current.used <= usual * .7 -> Saying("今天比平时省电",detail)
        else -> Saying("今天用得和平时差不多",detail)
    }
}

// Things to say about this very moment. They come before the comparison above.
internal fun liveSaying(l: Live, c: Config, charge: FullCharge?): Saying? {
    val r = l.raw
    val temp = r.temp
    if (temp != null && temp >= c.heat) return Saying(
        if (r.kind != 0) "电池有点热，可以先拔线凉一凉" else "电池有点热，先歇一会儿再用",
        "现在 ${temp.f()} °C。提醒温度设的是 ${c.heat} °C，可以在「充电和温度提醒」里改。",true)
    if (r.kind == 0) return null
    val left = l.remainingMs
    val goal = l.targetMs
    return when {
        l.slow -> Saying("充进去的没有用掉的多","可以先放下手机，或者换一个功率大些的充电器。接电脑的 USB 口充电本来就慢。",true)
        r.level >= 100 && charge != null -> Saying("从 ${charge.from}% 充满，用了 ${duration(charge.ms)}")
        r.level >= 100 || left == null -> null
        goal != null && goal < left -> Saying("大约 ${stamp(r.time+goal,"HH:mm")} 到 ${c.limit}%，${stamp(r.time+left,"HH:mm")} 充满")
        else -> Saying("大约 ${stamp(r.time+left,"HH:mm")} 充满")
    }
}

// From plugging in to the first 100%, without the time it stayed on the charger afterwards.
internal data class FullCharge(val from: Int, val ms: Long)
internal fun fullCharge(rows: List<Point>, start: Long, from: Int): FullCharge? {
    if (from > 90) return null
    val end = rows.firstOrNull { it.time >= start && it.level >= 100 } ?: return null
    return FullCharge(from,end.time-start).takeIf { it.ms > 0 }
}

@Composable
internal fun SayingRow(s: Saying) {
    val context = LocalContext.current
    val tint = if (s.warn) Amber else Mint
    val detail = s.detail?.let { deviceText(it) }
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).then(if (detail == null) Modifier else Modifier.clickable(role = Role.Button) {
        android.app.AlertDialog.Builder(context).setTitle(s.text).setMessage(detail).setPositiveButton("知道了",null).show()
    }).padding(horizontal = 19.dp,vertical = 9.dp).testTag("saying"),verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(23.dp).background(tint.copy(alpha = .14f),CircleShape)) {
            val u = size.width / 23f
            if (s.warn) {
                drawLine(tint,Offset(11.5f*u,5.8f*u),Offset(11.5f*u,12.6f*u),2.5f*u,StrokeCap.Round)
                drawCircle(tint,1.45f*u,Offset(11.5f*u,16.7f*u))
            } else drawPath(Path().apply { moveTo(6.2f*u,11.7f*u); lineTo(10f*u,15.4f*u); lineTo(16.8f*u,7.8f*u) },
                tint,style = Stroke(2.2f*u,cap = StrokeCap.Round,join = StrokeJoin.Round))
        }
        Spacer(Modifier.width(10.dp))
        Text(s.text,Modifier.weight(1f),fontSize = 16.sp,lineHeight = 22.sp,fontWeight = FontWeight.Medium)
        if (detail != null) Chevron()
    }
}
