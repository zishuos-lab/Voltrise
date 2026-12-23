package dev.voltlog.s25

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.*

@Composable
fun HistoryPage(app: VoltApp) {
    var hours by rememberSaveable { mutableIntStateOf(2) }
    var metric by rememberSaveable { mutableIntStateOf(0) }
    var onlyCharge by rememberSaveable { mutableStateOf(false) }
    var count by rememberSaveable { mutableIntStateOf(30) }
    val live by app.live.collectAsStateWithLifecycle()
    val all = displayRecords(app,live?.session)
    val sessions = if (onlyCharge) all.filter { it.kind != 0 } else all
    val from = java.time.LocalDate.now().minusDays(6).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val recent = all.filter { it.closed && it.kind != 0 && !it.interrupted && it.last>=from }
    val range = listOf(1,6,24,168,720)[hours] * 3600000L
    var until by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var graph by remember(range) { mutableStateOf<List<Trend>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(range,lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val end = System.currentTimeMillis()
                val result = runCatching { app.dao.trends(end - range,end,max(15000,range / 440)) }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                failed = result.isFailure
                graph = result.getOrNull()
                until = end
                delay(30000)
            }
        }
    }
    LazyColumn(contentPadding = PagePadding,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Sheet {
                Segments(listOf(tr(R.string.range_1h),tr(R.string.range_6h),tr(R.string.range_24h),tr(R.string.range_7d),tr(R.string.range_30d)),hours) { hours = it }
                Segments(listOf(tr(R.string.level),tr(R.string.current),tr(R.string.temperature)),metric) { metric = it }
                when {
                    failed -> Hint(tr(R.string.curve_failed),Amber)
                    graph == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    else -> TrendChart(graph.orEmpty(),metric,until - range,until)
                }
            }
        }
        item {
            Sheet {
                Title(tr(R.string.week_charging))
                Text(if (recent.isEmpty()) tr(R.string.week_none) else timeSpan(recent.sumOf { it.span }),
                    fontSize=24.sp,lineHeight=32.sp,fontWeight=FontWeight.Bold)
                if (recent.isNotEmpty()) PairLine(tr(R.string.week_average,recent.size),timeSpan(recent.sumOf { it.span } / recent.size))
                if (live?.session?.let { it.kind != 0 && !it.closed } == true) Hint(tr(R.string.week_not_this))
                Help(tr(R.string.week_help),tr(R.string.week_help_text))
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp),verticalAlignment = Alignment.CenterVertically) {
                Title(tr(R.string.all_records))
                Spacer(Modifier.weight(1f))
                FilterChip(selected = onlyCharge,onClick = { onlyCharge = !onlyCharge },label = { Text(tr(R.string.only_charges)) })
            }
        }
        if (sessions.isEmpty()) item { Sheet { Hint(tr(R.string.history_empty)) } }
        items(sessions.take(count),key = { it.start }) { ChargeRow(it,app) }
        if (sessions.size > count) item {
            TextButton(onClick = { count += 30 },modifier = Modifier.fillMaxWidth()) { Text(tr(R.string.older)) }
        }
    }
}

@Composable
private fun TrendChart(data: List<Trend>, metric: Int, start: Long, end: Long) {
    val points = remember(data,metric) { data.mapNotNull { p ->
        (when (metric) { 0 -> p.level; 1 -> p.ma; else -> p.temp })?.let { p.time to it }
    } }
    if (points.isEmpty()) {
        Box(Modifier.height(155.dp).fillMaxWidth(),contentAlignment = Alignment.Center) {
            Hint(if (metric == 1) tr(R.string.curve_current_wait) else tr(R.string.curve_none))
        }
        return
    }
    val unit = listOf("%"," mA"," °C")[metric]
    val color = listOf(Mint,Blue,Amber)[metric]
    val min = points.minOf { it.second }
    val max = points.maxOf { it.second }
    val spread = max(max - min,if (metric == 1) 50.0 else 1.0)
    val lo = if (metric == 0) 0.0 else min - spread * .12
    val hi = if (metric == 0) 100.0 else max + spread * .12
    val range = end - start
    var cursor by remember(start,metric) { mutableLongStateOf(end) }
    val focus = points.minBy { abs(it.first - cursor) }
    fun value(n: Double) = n.f(when(metric) { 1 -> 0; 0 -> 0; else -> 1 }) + unit
    Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
        Text(value(focus.second),color = color,fontWeight = FontWeight.Bold,fontSize = 24.sp)
        Spacer(Modifier.weight(1f))
        Hint(dayTime(focus.first))
    }
    val grid = White.copy(alpha = .10f)
    val axis = Dim.copy(alpha = .6f)
    val dot = Panel
    TimeFlow { Row(Modifier.fillMaxWidth()) {
    Column(Modifier.weight(1f)) {
    Canvas(Modifier.fillMaxWidth().height(142.dp).padding(horizontal = 5.dp,vertical = 6.dp)
        .pointerInput(start,metric) {
            detectTapGestures { pos -> cursor = start + (range * (pos.x / size.width.toDouble())).toLong() }
        }) {
        fun x(t: Long) = ((t - start).toDouble() / range * size.width).toFloat()
        fun y(n: Double) = ((hi - n) / (hi - lo) * size.height).toFloat()
        for (i in 0..4) {
            val position = size.height * i / 4
            drawLine(grid,Offset(0f,position),Offset(size.width,position),1.dp.toPx())
        }
        if (lo < 0 && hi > 0) drawLine(axis,Offset(0f,y(0.0)),Offset(size.width,y(0.0)),1.dp.toPx())
        val path = Path()
        var last: Long? = null
        for ((at,v) in points) {
            val a = x(at); val b = y(v)
            if (last == null || at - last > max(180000L,range / 180)) {
                path.moveTo(a,b)
                drawCircle(color,1.8.dp.toPx(),Offset(a,b))
            } else path.lineTo(a,b)
            last = at
        }
        drawPath(path,color,style = Stroke(2.dp.toPx(),cap = StrokeCap.Round,join = StrokeJoin.Round))
        val where = Offset(x(focus.first),y(focus.second))
        drawLine(color.copy(alpha=.32f),Offset(where.x,0f),Offset(where.x,size.height),1.dp.toPx())
        drawCircle(color,5.dp.toPx(),where)
        drawCircle(dot,2.dp.toPx(),where)
    }
    TimeAxis(listOf(start,start+range/2,end).map { if (range > 86400000L) stamp(it,tr(R.string.pattern_short)) else stamp(it,"HH:mm") })
    }
    if (metric == 0) Column(Modifier.height(142.dp).padding(start = 4.dp),
        horizontalAlignment = Alignment.End,verticalArrangement = Arrangement.SpaceBetween) {
        for (mark in listOf("100%","50%","0%"))
            Text(mark,fontSize = 11.sp,lineHeight = 14.sp,color = Dim)
    }
    } }
    HorizontalDivider()
    PairLine(tr(R.string.low_high),value(min) + "  /  " + value(max))
    Help(tr(R.string.curve_help),tr(R.string.curve_help_text))
}
