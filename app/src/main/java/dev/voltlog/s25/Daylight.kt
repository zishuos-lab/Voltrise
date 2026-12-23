package dev.voltlog.s25

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.*

// The hour of the day in the landscape. The real sunrise and sunset are calculated on the phone, so
// this needs neither the network nor a permission.
private fun colors(vararg v: Long) = v.map { Color(it) }

// sky from top to horizon, hills from far to near, water from far to near.
// night: 1 when the picture is so dark that the words on it are white. stars: how many are out.
internal enum class Phase(val night: Float,val stars: Float,val sky: List<Color>,val hill: List<Color>,val water: List<Color>,val tint: Color) {
    NIGHT(1f,1f,colors(0xFF0C1230,0xFF1E2A5C,0xFF43518F),colors(0xFF4A568C,0xFF364274,0xFF27315F,0xFF121A38),
        colors(0xFF6272AC,0xFF323F7A,0xFF1A224C),Color.White),
    DAWN(1f,.3f,colors(0xFF29386E,0xFF7A75B4,0xFFF7B79F),colors(0xFF8A86BC,0xFF636499,0xFF474B80,0xFF232A54),
        colors(0xFFE3AEAA,0xFF7F7DB4,0xFF3A4381),Color(0xFFFFF0F0)),
    MORNING(0f,0f,colors(0xFFB4DAFC,0xFFE6F1F8,0xFFFFEDC2),colors(0xFFBCD3DF,0xFF92B8CC,0xFF6896B2,0xFF2F5B7C),
        colors(0xFFE3F1EE,0xFF93CBDD,0xFF4C99BE),Color.White),
    NOON(0f,0f,colors(0xFF7FC3F8,0xFFBDE2FB,0xFFE9F7FB),colors(0xFFA8D1D4,0xFF7BB9B6,0xFF4F9994,0xFF1D5E61),
        colors(0xFFC3ECF2,0xFF5AC1D6,0xFF1F8DB3),Color.White),
    AFTERNOON(0f,0f,colors(0xFFA5CDF3,0xFFE4ECEB,0xFFFFE3A6),colors(0xFFC6CCC4,0xFFA0B2AC,0xFF7B9490,0xFF3C5B62),
        colors(0xFFF0EAD2,0xFF98C5C5,0xFF4D90A5),Color(0xFFFFF8E8)),
    EVENING(0f,0f,colors(0xFFF3C3B4,0xFFFFDAA6,0xFFFFBE66),colors(0xFFD9A896,0xFFB88497,0xFF8D618D,0xFF4A3563),
        colors(0xFFFFD398,0xFFE0A08C,0xFF976B9C),Color(0xFFFFE2C4)),
    DUSK(1f,.25f,colors(0xFF2C2D63,0xFF864D8C,0xFFF28B68),colors(0xFF875F96,0xFF5D4784,0xFF423771,0xFF1E1D48),
        colors(0xFFE58F7C,0xFF7D5290,0xFF352F68),Color(0xFFFFE6E0))
}

// Between two phases. sun: share of the way from sunrise to sunset, below 0 or above 1 while it is
// down. moon: the same for the night.
internal data class Daylight(val from: Phase,val to: Phase,val mix: Float,val sun: Float,val moon: Float) {
    val night get() = from.night+(to.night-from.night)*mix
    val stars get() = from.stars+(to.stars-from.stars)*mix
    val dark get() = night > .5f
    fun blend(pick: (Phase) -> Color) = lerp(pick(from),pick(to),mix)

    companion object {
        fun of(p: Phase) = Daylight(p,p,0f,when (p) {
            Phase.DAWN -> -.02f; Phase.MORNING -> .2f; Phase.NOON -> .5f; Phase.AFTERNOON -> .72f
            Phase.EVENING -> .94f; Phase.DUSK -> 1.02f; Phase.NIGHT -> 1.5f },if (p == Phase.NIGHT) .45f else -1f)

        fun at(time: Long,lat: Double,lon: Double): Daylight {
            val utc = Instant.ofEpochMilli(time).atOffset(ZoneOffset.UTC)
            val minute = utc.hour*60+utc.minute+utc.second/60.0
            // Low precision solar position, good to a few minutes.
            val g = 2*PI/365*(utc.dayOfYear-1+(minute/60-12)/24)
            val equation = 229.18*(.000075+.001868*cos(g)-.032077*sin(g)-.014615*cos(2*g)-.040849*sin(2*g))
            val tilt = .006918-.399912*cos(g)+.070257*sin(g)-.006758*cos(2*g)+.000907*sin(2*g)-.002697*cos(3*g)+.00148*sin(3*g)
            val phi = Math.toRadians(lat.coerceIn(-89.0,89.0))
            // Minutes from sunrise to noon. Near the poles the day is never shown shorter than two hours
            // or longer than 22, so the picture still tells the time there.
            val half = (4*Math.toDegrees(acos(((sin(Math.toRadians(-.833))-sin(phi)*sin(tilt))/(cos(phi)*cos(tilt)))
                .coerceIn(-1.0,1.0)))).coerceIn(60.0,660.0)
            val x = ((minute+equation+4*lon) % 1440+1440) % 1440-720 // minutes from noon by the sun
            val glow = min(80.0,(720-half)*.8)
            val low = min(35.0,half*.15)
            val marks = listOf(-half-glow to Phase.NIGHT,-half-glow*.3 to Phase.DAWN,-half+low*1.6 to Phase.MORNING,
                -half*.5 to Phase.MORNING,-half*.2 to Phase.NOON,half*.2 to Phase.NOON,half*.5 to Phase.AFTERNOON,
                half*.72 to Phase.AFTERNOON,half-low to Phase.EVENING,half+glow*.25 to Phase.DUSK,half+glow to Phase.NIGHT)
            val sun = ((x+half)/(2*half)).toFloat()
            val dark = 1440-2*half
            val moon = ((if (x >= half) x-half else x+1440-half)/dark).toFloat().takeIf { it <= 1f } ?: -1f
            val i = marks.indexOfLast { it.first <= x }
            if (i < 0 || i == marks.lastIndex) return Daylight(Phase.NIGHT,Phase.NIGHT,0f,sun,moon)
            val (a,b) = marks[i] to marks[i+1]
            val s = ((x-a.first)/(b.first-a.first)).toFloat()
            return Daylight(a.second,b.second,s*s*(3-2*s),sun,moon)
        }
    }
}

// The place to calculate for is the main city of the time zone the phone is set to. Nothing else is asked.
internal object Zones {
    @Volatile private var known: Pair<String,Pair<Double,Double>>? = null
    fun place(context: Context,zone: ZoneId = ZoneId.systemDefault()): Pair<Double,Double> {
        known?.takeIf { it.first == zone.id }?.let { return it.second }
        val line = runCatching { context.resources.openRawResource(R.raw.zones).bufferedReader().useLines { all ->
            all.firstOrNull { it.startsWith(zone.id+" ") } } }.getOrNull()?.split(' ')
        // An unknown zone still has its clock, and that gives the longitude.
        val at = if (line?.size == 3) line[1].toDouble() to line[2].toDouble()
            else 25.0 to zone.rules.getOffset(Instant.now()).totalSeconds/240.0
        known = zone.id to at
        return at
    }
}
