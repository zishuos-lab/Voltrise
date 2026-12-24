package dev.voltlog.s25

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle

private fun line(name: String,data: String) = ImageVector.Builder(name,24.dp,24.dp,24f,24f)
    .addPath(addPathNodes(data),stroke = SolidColor(Color.Black),strokeLineWidth = 1.7f,strokeLineCap = StrokeCap.Round,strokeLineJoin = StrokeJoin.Round).build()
private val pictures = Shape.entries.associateWith { line(it.name,it.sign.path) }

private const val LOW = 20

@Composable
fun DevicesCard(host: BatteryActivity) {
    val desk = host.app.devices
    val s by desk.state.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(s.on,owner) { if (s.on) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { desk.watch() } }
    if (!s.on || s.list.isEmpty()) return
    Sheet(Modifier.testTag("devices")) {
        Title(tr(R.string.devices_title))
        s.list.forEachIndexed { i,g ->
            if (i > 0) HorizontalDivider(thickness = .6.dp)
            Device(g)
        }
    }
}

// Shown when Bluetooth earbuds are connected and the question was never answered.
@Composable
fun DevicesQuestion(host: BatteryActivity) = Sheet {
    Title(tr(R.string.devices_card))
    Hint(tr(R.string.devices_card_note))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { host.startDevices() }) { Text(tr(R.string.sky_on),fontSize = 16.sp) }
        TextButton(onClick = { host.app.devices.turn(false) }) { Text(tr(R.string.no_thanks),fontSize = 16.sp) }
    }
}

@Composable
private fun Device(g: Gadget) {
    val known = g.level != null || g.parts.isNotEmpty()
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},verticalAlignment = Alignment.CenterVertically) {
        val ink = if (known) Color(0xFF1597A6) else Dim
        Box(Modifier.size(38.dp).background(ink.copy(alpha = .14f),CircleShape),contentAlignment = Alignment.Center) {
            Icon(pictures.getValue(g.shape),null,Modifier.size(23.dp),tint = ink)
        }
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(g.name,Modifier.weight(1f),fontSize = 16.sp,lineHeight = 22.sp,fontWeight = FontWeight.Medium)
                g.level?.let { Text(ltr("$it%"),Modifier.padding(start = 10.dp),fontSize = 18.sp,fontWeight = FontWeight.Bold,color = tone(it)) }
            }
            when {
                g.parts.isNotEmpty() -> Parts(g.parts)
                g.level != null -> Gauge(g.level)
                else -> Hint(tr(R.string.device_no_level))
            }
        }
    }
}

@Composable
private fun Parts(parts: Map<Part,Int>) {
    // Next to each other only while every word still fits beside a full 100%.
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = with(LocalDensity.current) {
            fun width(t: String,sp: Int,w: FontWeight) = measurer.measure(t,style.merge(TextStyle(fontSize = sp.sp,fontWeight = w)),softWrap = false).size.width
            parts.keys.maxOf { width(tr(it.title),13,FontWeight.Normal) } + width("100%",14,FontWeight.Bold) + 3.dp.roundToPx() <=
                (constraints.maxWidth - (parts.size - 1) * 14.dp.roundToPx()) / parts.size
        }
        if (wide) SideBySide(parts) else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { Below(parts) }
    }
}
@Composable
private fun SideBySide(parts: Map<Part,Int>) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        for ((p,n) in parts) Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr(p.title),Modifier.weight(1f),fontSize = 13.sp,lineHeight = 18.sp,color = Dim,maxLines = 1)
                Text(ltr("$n%"),fontSize = 14.sp,lineHeight = 18.sp,fontWeight = FontWeight.Bold,color = tone(n),maxLines = 1)
            }
            Gauge(n)
        }
    }
}
@Composable
private fun Below(parts: Map<Part,Int>) {
    for ((p,n) in parts) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Spread {
            Text(tr(p.title),fontSize = 14.sp,lineHeight = 20.sp,color = Dim)
            Text(ltr("$n%"),fontSize = 15.sp,lineHeight = 20.sp,fontWeight = FontWeight.Bold,color = tone(n))
        }
        Gauge(n)
    }
}
@Composable private fun tone(level: Int) = if (level <= LOW) Amber else White
@Composable
private fun Gauge(level: Int) = Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Raised)) {
    Box(Modifier.fillMaxHeight().fillMaxWidth(level.coerceIn(0,100)/100f).clip(CircleShape)
        .background(if (level <= LOW) SolidColor(Amber) else Brush.horizontalGradient(listOf(Color(0xFF24BE8C),Color(0xFF0E96BE)))))
}
