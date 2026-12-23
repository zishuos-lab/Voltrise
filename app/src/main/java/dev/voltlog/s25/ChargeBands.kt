package dev.voltlog.s25

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// How long each part of one charge took. The last part is always the slow one, and this shows it.
internal data class Band(val from: Int, val to: Int, val ms: Long) {
    val speed get() = (to - from) / (ms / 60_000.0) // percent per minute
}

internal fun chargeBands(rows: List<Point>): List<Band> {
    val r = rows.filter { it.plugged != 0 }
    val first = r.firstOrNull()?.level ?: return emptyList()
    val top = r.maxOf { it.level }
    if (top - first < 10) return emptyList()
    // Do not make a part of one or two percent, its time would mean little.
    val inner = listOf(20,50,80,90).filter { it - first >= 3 && top - it >= 3 }
    val marks = listOf(first) + inner + top
    val reached = marks.map { m -> r.indexOfFirst { it.level >= m } }
    return marks.indices.drop(1).mapNotNull { i ->
        val a = reached[i-1]
        val b = reached[i]
        val whole = (a until b).all { r[it+1].time - r[it].time <= GAP_LIMIT }
        Band(marks[i-1],marks[i],r[b].time - r[a].time).takeIf { whole && it.ms >= 1000 }
    }
}

@Composable
internal fun ChargeBands(bands: List<Band>) {
    if (bands.isEmpty()) return
    val best = bands.maxOf { it.speed }
    Column(Modifier.testTag("bands"),verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text("每一段用了多久",fontSize = 16.sp,fontWeight = FontWeight.Medium)
        for (b in bands) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Spread {
                Text("${b.from}% → ${b.to}%",Modifier.padding(end = 8.dp),fontSize = 15.sp,lineHeight = 21.sp,color = Dim)
                Text(duration(b.ms),fontSize = 15.sp,lineHeight = 21.sp)
            }
            Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Raised)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((b.speed / best).toFloat().coerceIn(.02f,1f)).clip(CircleShape).background(Mint))
            }
        }
        Hint("绿条越长，充得越快")
        val last = bands.last()
        if (last.to == 100 && last.from >= 80 && bands.size > 1) Help("为什么最后一段最慢？".takeIf { last.speed == bands.minOf { it.speed } } ?: "为什么快慢不一样？",
            deviceText("快充满时，手机会主动放慢充电来保护电池。边充边用、电池发热，也会让某一段变慢。赶时间的话，充到 80% 到 90% 就可以走了。"))
        else Help("为什么快慢不一样？",deviceText("电量越高，手机充得越慢。边充边用、电池发热，也会让某一段变慢。"))
    }
}
