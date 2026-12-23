package dev.voltlog.s25

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Day = lightColorScheme(
    background = Color(0xFFF2F2F4),surface = Color(0xFFFCFCFE),surfaceVariant = Color(0xFFECECEF),
    onBackground = Color(0xFF101012),onSurface = Color(0xFF101012),onSurfaceVariant = Color(0xFF68696D),
    primary = Color(0xFF5256CC),onPrimary = Color.White,secondary = Color(0xFF10774C),
    secondaryContainer = Color(0xFFE3EEFF),onSecondaryContainer = Color(0xFF225CDB),
    error = Color(0xFFB14B05),outlineVariant = Color(0xFFDEDEE1),outline = Color(0xFF97979D)
)
private val Night = darkColorScheme(
    background = Color.Black,surface = Color(0xFF19191B),surfaceVariant = Color(0xFF2A2A2D),
    onBackground = Color(0xFFF8F8FA),onSurface = Color(0xFFF8F8FA),onSurfaceVariant = Color(0xFFAEAEB4),
    primary = Color(0xFFA4ACFF),onPrimary = Color(0xFF042552),secondary = Color(0xFF6DD797),
    secondaryContainer = Color(0xFF203B62),onSecondaryContainer = Color(0xFF9DC4FF),
    error = Color(0xFFFFAD6C),outlineVariant = Color(0xFF373739),outline = Color(0xFF8D8D93)
)
@Composable
fun VoltTheme(dark: Boolean = isSystemInDarkTheme(),content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Night else Day) {
        CompositionLocalProvider(LocalContentColor provides White) {
            ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(letterSpacing = 0.sp),content)
        }
    }
}

val Base @Composable get() = MaterialTheme.colorScheme.background
val Panel @Composable get() = MaterialTheme.colorScheme.surface
val Raised @Composable get() = MaterialTheme.colorScheme.surfaceVariant
val Blue @Composable get() = MaterialTheme.colorScheme.primary
val Mint @Composable get() = MaterialTheme.colorScheme.secondary
val White @Composable get() = MaterialTheme.colorScheme.onSurface
val Dim @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
val Amber @Composable get() = MaterialTheme.colorScheme.error
val Hairline @Composable get() = MaterialTheme.colorScheme.outlineVariant
val SectionShape = RoundedCornerShape(26.dp)
val PagePadding = PaddingValues(start = 11.dp, end = 11.dp, top = 1.dp, bottom = 30.dp)

@Composable
fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PagePadding),
        verticalArrangement = Arrangement.spacedBy(14.dp),content = content)
}
@Composable
fun Group(modifier: Modifier = Modifier,content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().layered().clip(SectionShape).background(Panel).then(modifier),content = content)
}
@Composable
fun Sheet(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Group(modifier) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 19.dp,vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),content = content)
    }
}
@Composable
fun Title(text: String) = Text(text,Modifier.semantics { heading() },color = White,fontSize = 17.sp,fontWeight = FontWeight.Medium)
@Composable
fun Hint(text: String,color: Color = Dim) = Text(text,fontSize = 14.sp,lineHeight = 21.sp,color = color)
@Composable
fun PairLine(label: String,value: String,color: Color = White) {
    Spread {
        Text(label,Modifier.padding(end = 6.dp),fontSize = 15.sp,lineHeight = 21.sp,color = Dim)
        Text(value,color = color,fontSize = 15.sp,lineHeight = 21.sp)
    }
}
// Two pieces at the two ends of a line. With large fonts the second moves below the first,
// instead of both being squeezed until words break in the middle.
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Spread(modifier: Modifier = Modifier,content: @Composable FlowRowScope.() -> Unit) =
    FlowRow(modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,content = content)

@Composable
private fun textWidths(labels: List<String>): List<Int> {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.merge(TextStyle(fontSize = 14.sp,fontWeight = FontWeight.Bold))
    val density = LocalDensity.current
    return remember(labels,style,density) { labels.map { measurer.measure(it,style,softWrap = false).size.width } }
}

// Evenly spaced marks below a curve. Shows only the two ends when all of them do not fit.
@Composable
fun TimeAxis(labels: List<String>,modifier: Modifier = Modifier) {
    val widths = textWidths(labels)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
        val shown = if (widths.sum() + gap * (labels.size - 1) <= constraints.maxWidth) labels
            else listOf(labels.first(),labels.last())
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
            shown.forEach { Text(it,fontSize = 14.sp,lineHeight = 20.sp,color = Dim,maxLines = 1) }
        }
    }
}

@Composable
fun Segments(labels: List<String>,chosen: Int,select: (Int) -> Unit) {
    val widths = textWidths(labels)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val room = constraints.maxWidth - with(LocalDensity.current) { 6.dp.roundToPx() }
        // Longer labels get more room. If any would still break, use more lines of buttons.
        val total = labels.sumOf { 2 + it.length }
        val oneLine = labels.indices.all { widths[it] <= room * (2 + labels[it].length) / total }
        val perLine = if (oneLine) labels.size
            else (labels.size - 1 downTo 2).firstOrNull { widths.max() <= room / it } ?: 1
        Column(Modifier.fillMaxWidth().clip(if (oneLine) CircleShape else RoundedCornerShape(23.dp))
            .background(Raised).padding(3.dp)) {
            labels.indices.chunked(perLine).forEach { line ->
                Row(Modifier.fillMaxWidth()) {
                    line.forEach { i ->
                        val current = i == chosen
                        val color by animateColorAsState(if (current) Panel else Panel.copy(alpha = 0f),label = "selected")
                        Box(Modifier.weight(if (oneLine) 2f + labels[i].length else 1f).heightIn(min = 40.dp)
                            .clip(CircleShape).background(color)
                            .selectable(selected = current,role = Role.Tab) { select(i) }.padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center) {
                            Text(labels[i],fontSize = 14.sp,color = if (current) Blue else Dim,
                                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                    if (!oneLine) repeat(perLine - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
@Composable
fun GroupAction(label: String, action: () -> Unit) {
    HorizontalDivider(Modifier.padding(horizontal = 19.dp),thickness = .6.dp)
    Box(Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable(role = Role.Button,onClick = action).padding(10.dp),
        contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label,fontSize = 16.sp,fontWeight = FontWeight.Medium,color = Blue)
            Chevron()
        }
    }
}

@Composable
fun Help(title: String, message: String, value: String? = null) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(role = Role.Button) {
        android.app.AlertDialog.Builder(context).setTitle(title).setMessage(message)
            .setPositiveButton(tr(R.string.got_it),null).show()
    }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(23.dp).background(Blue.copy(alpha=.13f),CircleShape),contentAlignment=Alignment.Center) {
            Text("?",color=Blue,fontSize=15.sp,lineHeight=18.sp,fontWeight=FontWeight.Bold)
        }
        Spacer(Modifier.width(9.dp))
        Text(title,Modifier.weight(1f),color=Blue,fontSize=14.sp,lineHeight=21.sp)
        if (value == null) Chevron() else {
            Spacer(Modifier.width(8.dp))
            Text(value,fontSize=15.sp,lineHeight=21.sp)
        }
    }
}
