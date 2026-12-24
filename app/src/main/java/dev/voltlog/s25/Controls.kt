package dev.voltlog.s25

import android.widget.SeekBar
import android.widget.Switch
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import kotlin.math.roundToInt
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

// Original one-colour glyphs on the same 24 x 24 coordinate grid.
enum class Symbol(val tint: Color,val data: String) {
    BATTERY(Color(0xFF65C037),"M10 2h4v2h1a3 3 0 0 1 3 3v12a3 3 0 0 1 -3 3H9a3 3 0 0 1 -3 -3V7a3 3 0 0 1 3 -3h1Z"),
    BELL(Color(0xFFED6E22),"M10.4 3a1.6 1.6 0 0 1 3.2 0V4Q19 5 19 11v3l2 2.2q1 1.8 -1 1.8H4q-2 0 -1 -1.8L5 14v-3q0 -6 5.4 -7ZM9 19.4a3.1 3.1 0 0 0 6 0Z"),
    HISTORY(Color(0xFF367DFA),"M12 2A10 10 0 1 0 12 22A10 10 0 1 0 12 2ZM12 4A8 8 0 1 1 12 20A8 8 0 1 1 12 4ZM11 6h2v5.6l4 2.5 -1 1.8 -5 -3.2Z"),
    REPORT(Color(0xFF5D76F7),"M3 11h4v10H3ZM10 3h4v18h-4ZM17 7h4v14h-4Z"),
    SHIELD(Color(0xFF3B88FA),"M12 1L21 5v6Q20.5 19 12 23Q3.5 19 3 11V5ZM6 12l4.7 4.5 7.8 -8 -1.6 -1.4 -6.3 6.5 -3.1 -3.1Z"),
    TUNE(Color(0xFF7956F8),"M2 6h3a3 3 0 0 1 6 0h11v2H11a3 3 0 0 1-6 0H2ZM2 16h11a3 3 0 0 1 6 0h3v2h-3a3 3 0 0 1-6 0H2Z"),
    INFO(Color(0xFF5695F4),"M12 2A10 10 0 1 0 12 22A10 10 0 1 0 12 2ZM10.8 6h2.4v2.6h-2.4ZM10.8 10.5h2.4V18h-2.4Z"),
    PLUG(Color(0xFF0BA99E),"M7 2h2v5h6V2h2v5h2v5q0 5 -5.7 6v4h-2.6v-4Q5 17 5 12V7h2Z"),
    SKY(Color(0xFF3E9BEF),"M7 20a5 5 0 0 1 -.6 -9.9A6.5 6.5 0 0 1 18.9 11.6A4.3 4.3 0 0 1 18 20Z"),
    PODS(Color(0xFF1597A6),"M7.6 3a4.6 4.6 0 0 0 -4.6 4.6c0 2.3 1.6 4 3.6 4.4V18.9a2 2 0 0 0 4 0V7.2C10.6 4.6 9.4 3 7.6 3ZM16.4 3a4.6 4.6 0 0 1 4.6 4.6c0 2.3 -1.6 4 -3.6 4.4V18.9a2 2 0 0 1 -4 0V7.2C13.4 4.6 14.6 3 16.4 3Z"),
    WIDGET(Color(0xFF3B82F0),"M4 3H10a1.5 1.5 0 0 1 1.5 1.5V10a1.5 1.5 0 0 1 -1.5 1.5H4A1.5 1.5 0 0 1 2.5 10V4.5A1.5 1.5 0 0 1 4 3ZM4 13.5H20a1.5 1.5 0 0 1 1.5 1.5V19.5a1.5 1.5 0 0 1 -1.5 1.5H4a1.5 1.5 0 0 1 -1.5 -1.5V15a1.5 1.5 0 0 1 1.5 -1.5ZM17.5 3a4.2 4.2 0 1 0 0 8.4a4.2 4.2 0 1 0 0 -8.4Z"),
    THEME(Color(0xFF17A092),"M5 3H19a3 3 0 0 1 3 3V18a3 3 0 0 1 -3 3H5a3 3 0 0 1 -3 -3V6a3 3 0 0 1 3 -3ZM4.5 17.8H19.5L15.2 11.8L12.4 15.2L9 10.4ZM16.4 5.8a1.8 1.8 0 1 0 0 3.6a1.8 1.8 0 1 0 0 -3.6Z"),
    GLOBE(Color(0xFF2F9BC4),"M12 2A10 10 0 1 0 12 22A10 10 0 1 0 12 2ZM12 3.8A8.2 8.2 0 1 1 12 20.2A8.2 8.2 0 1 1 12 3.8Z" +
        "M12 4A4.7 8 0 1 0 12 20A4.7 8 0 1 0 12 4ZM12 4A2.9 8 0 1 1 12 20A2.9 8 0 1 1 12 4ZM4 11h3.1v2H4ZM9.4 11h5.2v2H9.4ZM16.9 11H20v2h-3.1Z"),
    UPDATE(Color(0xFF4A7DF0),"M12 2L20 10H15V16H9V10H4ZM4 18.5H20V21.5H4Z"),
    BULB(Color(0xFFF0A21B),"M12 1.5A7.6 7.6 0 0 1 16 15.5V18H8V15.5A7.6 7.6 0 0 1 12 1.5ZM8.6 19.6H15.4V21.2Q15.4 22.5 14 22.5H10Q8.6 22.5 8.6 21.2Z"),
    TALK(Color(0xFF6A6CE8),"M5 3H19a3 3 0 0 1 3 3V14a3 3 0 0 1 -3 3H12.5L7 21.8V17H5a3 3 0 0 1 -3 -3V6a3 3 0 0 1 3 -3ZM6.5 7.2H17.5V9.2H6.5ZM6.5 11H14V13H6.5Z"),
    SAVE(Color(0xFF13A08C),"M10.7 2h2.6v9.2l3.3 -3.3 1.8 1.8 -6.4 6.4 -6.4 -6.4 1.8 -1.8 3.3 3.3ZM3 16h2.6v3.4h12.8V16H21v6H3Z")
}

@Composable
fun RoundIcon(icon: Symbol, modifier: Modifier = Modifier) {
    val mark = remember(icon) { PathParser().parsePathString(icon.data).toPath().apply { fillType = PathFillType.EvenOdd } }
    Canvas(modifier.size(28.dp).clip(CircleShape).background(Brush.linearGradient(
        listOf(lerp(icon.tint,Color.White,.09f),icon.tint,lerp(icon.tint,Color.Black,.045f))))) {
        val inset = size.minDimension * .18f
        val k = (size.minDimension - 2 * inset) / 24f
        drawContext.canvas.save()
        drawContext.canvas.translate(inset,inset)
        scale(k,k,Offset.Zero) { drawPath(mark,Color.White) }
        drawContext.canvas.restore()
    }
}

@Composable
fun RowDivider(icon: Boolean = true) {
    HorizontalDivider(Modifier.padding(start = if (icon) 62.dp else 19.dp,end = 19.dp),thickness = .6.dp)
}

@Composable
fun SettingRow(icon: Symbol,title: String,subtitle: String? = null,onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button,onClick = onClick)
        .padding(horizontal = 19.dp,vertical = 10.dp),verticalAlignment = Alignment.CenterVertically) {
        RoundIcon(icon)
        Spacer(Modifier.width(15.dp))
        Column(Modifier.weight(1f)) {
            Text(title,fontSize = 17.sp)
            subtitle?.let { Hint(it,Blue) }
        }
        Chevron()
    }
}

@Composable
fun Chevron() = Text("›", Modifier.padding(start = 9.dp), color = Dim, fontSize = 23.sp)

// DeviceDefault supplies different drawables per OEM. Keep the platform switch
// for touch, a11y and animation, with opaque shapes and explicit checked colors.
private fun switchColors(on: Long, off: Long) = ColorStateList(
    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
    intArrayOf(on.toInt(), off.toInt())
)

@Composable
fun Toggle(title: String,value: Boolean,icon: Symbol? = null,change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
        .toggleable(value,role = Role.Switch,onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            RoundIcon(icon)
            Spacer(Modifier.width(15.dp))
        }
        Text(title,Modifier.weight(1f),fontSize = 17.sp)
        Box(Modifier.width(.7.dp).height(24.dp).background(Hairline))
        Spacer(Modifier.width(10.dp))
        val dark = Panel.luminance() < .3f
        val track = remember(dark) {
            if (dark) switchColors(0xFFADB9FF, 0xFF747984)
            else switchColors(0xFF4657C6, 0xFF79808D)
        }
        val thumb = remember(dark) {
            if (dark) switchColors(0xFF17245A, 0xFFFFFFFF)
            else switchColors(0xFFFFFFFF, 0xFFF9FAFF)
        }
        AndroidView(
            factory = { context -> Switch(context).apply {
                fun px(dp: Int) = (resources.displayMetrics.density * dp).roundToInt()
                // The whole row is the switch for a screen reader; do not announce it twice.
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                isSaveEnabled = false
                showText = false
                splitTrack = false
                switchMinWidth = px(52)
                trackDrawable = GradientDrawable().apply {
                    setSize(px(52), px(28))
                    cornerRadius = px(14).toFloat()
                    setColor(android.graphics.Color.WHITE)
                }
                thumbDrawable = LayerDrawable(arrayOf(GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setSize(px(22), px(22))
                    setColor(android.graphics.Color.WHITE)
                })).apply {
                    setLayerInset(0,px(3),px(3),px(3),px(3))
                }
                isChecked = value
                jumpDrawablesToCurrentState()
            } },
            modifier = Modifier.widthIn(min = 48.dp).height(48.dp),
            update = { view ->
                view.trackTintList = track
                view.thumbTintList = thumb
                view.setOnCheckedChangeListener(null)
                if (view.isChecked != value) view.isChecked = value
                view.setOnCheckedChangeListener { _,v -> if (v != value) change(v) }
            }
        )
    }
}

@Composable
fun SystemRange(label: String,n: Int,lo: Int,hi: Int,unit: String,save: (Int) -> Unit) {
    val currentSave by rememberUpdatedState(save)
    var position by remember { mutableIntStateOf(n) }
    LaunchedEffect(n) { position = n }
    Column(Modifier.fillMaxWidth().padding(horizontal = 17.dp).padding(bottom = 16.dp)) {
        AndroidView(factory = { context -> SeekBar(context).apply {
            isSaveEnabled = false
            max = hi - lo
            progress = n - lo
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                private var dragging = false
                override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
                override fun onStopTrackingTouch(bar: SeekBar) {
                    dragging = false
                    currentSave(bar.progress + lo)
                }
                override fun onProgressChanged(bar: SeekBar,progress: Int,fromUser: Boolean) {
                    if (fromUser) {
                        position = lo + progress
                        if (!dragging) currentSave(position)
                    }
                }
            })
        } },modifier = Modifier.fillMaxWidth().height(44.dp),update = { bar ->
            bar.contentDescription = label
            bar.stateDescription = "$position$unit"
            if (bar.progress != position - lo) bar.progress = position - lo
        })
        Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp),horizontalArrangement = Arrangement.SpaceBetween) {
            Hint("$lo$unit")
            Text("$position$unit",fontSize = 16.sp,color = Blue)
            Hint("$hi$unit")
        }
    }
}
