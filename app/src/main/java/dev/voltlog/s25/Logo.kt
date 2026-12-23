package dev.voltlog.s25

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.TextUnit
import kotlin.math.min

// The name as a picture. The letters are drawn with one round line, so no font is needed. The right arm of
// the V rises above the word, and the i is a battery: charge below, empty above, its dot is the cap.
private const val LOGO_W = 179f
private const val LOGO_H = 46f
private const val PEN = 5.3f
private const val TOP = 13.85f
private const val FOOT = 42.65f
private class LogoArt {
    private fun path(d: String) = PathParser().parsePathString(d).toPath()
    val v = path("M2.65 16.5 L12.3 40 L26.8 4.5")
    // Each letter with the place where it starts. The line runs through 40 at the foot, 16.5 at the top of
    // small letters and 4.5 at the top of tall ones.
    val letters = listOf(30.45f to "M14.65 16.25 A12 12 0 1 1 14.64 16.25Z",64.35f to "M2.65 4.5 V40",
        73.05f to "M7.4 8.5 V33 Q7.4 40 14 40 M2.65 16.5 H13.8",93.55f to "M2.65 16.5 V40 M2.65 27 C2.65 20 6.5 16.5 12 16.5",
        125.65f to "M17.3 20.7 C15.8 17.8 13.2 16.25 10.2 16.25 C6 16.25 3.3 18.5 3.3 21.8 C3.3 25.6 6.7 26.9 10.4 27.9 C14.5 29 17.9 30.4 17.9 34.3 C17.9 37.9 14.8 40.25 10.5 40.25 C6.9 40.25 4 38.7 2.65 35.7",
        149.75f to "M3 28.2 H26.5 A11.9 12 0 1 0 22.7 36.9").map { (x,d) -> x to path(d) }
    private val left = 111.05f; private val right = left+10.6f
    private val line = TOP+(FOOT-TOP)*.34f
    private val round = CornerRadius(3.4f)
    val empty = Path().apply { addRoundRect(RoundRect(Rect(left,TOP,right,line),topLeft = round,topRight = round)) }
    val charge = Path().apply { addRoundRect(RoundRect(Rect(left,line,right,FOOT),bottomLeft = round,bottomRight = round)) }
    val cap = Offset((left+right)/2-3.1f,5.6f)
}

// Grows with the font size of the phone, and shrinks again where the row has no room for it.
@Composable
fun Logo(modifier: Modifier = Modifier,height: TextUnit) {
    val art = remember { LogoArt() }
    val ink = White
    val h = with(LocalDensity.current) { height.toDp() }
    Box(modifier,contentAlignment = Alignment.CenterStart) { Canvas(Modifier.size(h*(LOGO_W/LOGO_H),h).semantics { heading(); contentDescription = "Voltrise" }.testTag("logo")) {
        val k = min(size.height/LOGO_H,size.width/LOGO_W)
        translate(0f,(size.height-LOGO_H*k)/2) { scale(k,k,Offset.Zero) {
            val pen = Stroke(PEN,cap = StrokeCap.Round,join = StrokeJoin.Round)
            val low = Color(0xFF14A3B8); val high = Color(0xFF4AD6A0)
            drawPath(art.v,Brush.linearGradient(listOf(low,high),Offset(4f,36f),Offset(27f,5f)),style = pen)
            for ((x,p) in art.letters) translate(x,0f) { drawPath(p,ink,style = pen) }
            drawPath(art.empty,if (ink.luminance() > .5f) Color(0xFF46525B) else Color(0xFFC2D2D6))
            drawPath(art.charge,Brush.verticalGradient(listOf(high,low),TOP,FOOT))
            drawRoundRect(Color(0xFFFF9A35),art.cap,Size(6.2f,4.6f),CornerRadius(2.1f))
        } }
    } }
}
