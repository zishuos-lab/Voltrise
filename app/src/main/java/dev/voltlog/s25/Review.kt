package dev.voltlog.s25

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId

// Looking back: the lake shows an earlier moment, picked with a finger.
internal const val REVIEW_MS = DAY_MS
internal const val REVIEW_LEAST = 20 * 60_000L

// The reading that was in force at a time. null: nothing was recorded then. A sleeping phone may
// save samples far apart while recording is alive, so the limit is the one used for daily totals.
internal fun readingAt(rows: List<Point>, time: Long): Point? {
    val found = rows.binarySearchBy(time) { it.time }
    if (found >= 0) return rows[found]
    val after = rows.getOrNull(-found - 1)
    val before = rows.getOrNull(-found - 2)
    val near = listOfNotNull(before,after).minByOrNull { kotlin.math.abs(it.time - time) } ?: return null
    val whole = before != null && after != null && after.time - before.time <= USAGE_LIMIT
    return near.takeIf { whole || kotlin.math.abs(it.time - time) <= 90_000 }
}

internal fun momentLabel(time: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val days = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay() -
        Instant.ofEpochMilli(time).atZone(zone).toLocalDate().toEpochDay()
    return (when (days) { 0L -> "${tr(R.string.today)} "; 1L -> "${tr(R.string.yesterday)} "; else -> dayStamp(time) + " " }) + stamp(time,"HH:mm")
}

@Stable
internal class Review(val rows: List<Point>, val since: Long, val end: Long) {
    var at by mutableLongStateOf(end)
        private set
    val point by derivedStateOf { readingAt(rows,at) }
    // Keep the last known water level across a stretch without records. The words say there is none.
    val level by derivedStateOf { (point ?: rows.lastOrNull { it.time <= at } ?: rows.first()).level }
    var share: Float
        get() = ((at - since).toDouble() / (end - since)).toFloat()
        set(v) { at = since + ((end - since) * v.coerceIn(0f,1f).toDouble()).toLong() }
    val label get() = momentLabel(at,end)
    val state get() = point?.let { (if (it.plugged != 0) tr(R.string.was_plugged) else tr(R.string.not_charging)) + (it.temp?.let { t -> " · ${t.f()} °C" } ?: "") }
        ?: tr(R.string.no_record_then)
    companion object {
        fun of(rows: List<Point>, now: Long): Review? {
            val first = rows.firstOrNull() ?: return null
            return if (now - first.time < REVIEW_LEAST) null else Review(rows,first.time,now)
        }
    }
}

// Always at the same place on the picture, so the way back is where the way in was.
@Composable
internal fun ReviewButton(open: Boolean, modifier: Modifier, action: () -> Unit) {
    val dark = Base.luminance() < .3f
    val ink = if (dark) Color(0xFFF6F6FF) else Color(0xFF222447)
    val mark = remember { PathParser().parsePathString(Symbol.HISTORY.data).toPath().apply { fillType = PathFillType.EvenOdd } }
    Box(modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button,onClick = action).testTag("review"),
        contentAlignment = Alignment.Center) {
        Row(Modifier.background(if (dark) Color(0xB3191D3D) else Color(0xCCFFFFFF),CircleShape).padding(horizontal = 12.dp,vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!open) {
                Canvas(Modifier.size(16.dp)) { scale(size.width/24f,size.height/24f,Offset.Zero) { drawPath(mark,ink) } }
                Spacer(Modifier.width(5.dp))
            }
            Text(if (open) tr(R.string.review_back) else tr(R.string.review),color = ink,fontSize = 14.sp,lineHeight = 20.sp,fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
internal fun ReviewBar(r: Review) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 19.dp,vertical = 12.dp)) {
        Hint(tr(R.string.review_hint))
        TimeFlow {
        Slider(r.share,{ r.share = it },Modifier.fillMaxWidth().testTag("reviewSlider").semantics {
            contentDescription = tr(R.string.review_time)
            stateDescription = listOfNotNull(r.label,r.point?.let { "${it.level}%" },r.state).joinToString(", ")
        },colors = SliderDefaults.colors(thumbColor = Blue,activeTrackColor = Blue,inactiveTrackColor = Raised))
        TimeAxis(listOf(momentLabel(r.since,r.end),tr(R.string.now)))
        }
    }
}
