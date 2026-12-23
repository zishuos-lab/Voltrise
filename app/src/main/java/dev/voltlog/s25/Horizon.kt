package dev.voltlog.s25

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.*
import kotlin.random.Random
import kotlinx.coroutines.delay

// Landscape coordinates use a 390 x 278 artboard. The lake is the battery: it grows and shrinks
// with the level, and bare rings show where the water used to be. The sky follows the time of day.
internal const val LAKE_W = 390f
internal const val LAKE_H = 278f

// How large the lake is drawn, 1 being the whole basin. Slightly more at the top, so that a full
// battery reaches every edge.
internal fun lakeSize(level: Float): Float {
    val f = level.coerceIn(0f,1f)
    val brim = ((f - .6f) / .4f).coerceAtLeast(0f)
    return (f.pow(.62f) * (1f + .45f * brim * brim)).coerceAtLeast(.1f)
}

private const val LAKE_X = 214f
private const val LAKE_Y = 214f

private fun reach(a: Float) = 1f+.10f*sin(2*a+.6f)+.07f*sin(3*a+1.9f)+.035f*sin(5*a+.4f)
// The lake size at which the water arrives at a point.
private fun arrival(x: Float, y: Float): Float {
    val u = (x-LAKE_X)/252f
    val v = (y-LAKE_Y)/(if (y < LAKE_Y) 40f else 66f)
    return hypot(u,v)/reach(atan2(v,u))
}

// One closed, smooth shoreline with a few bays.
internal fun shoreline(size: Float): Path {
    val n = 40
    val p = List(n) { i ->
        val a = 2*PI.toFloat()*i/n
        val r = size*reach(a)
        Offset(LAKE_X+252f*r*cos(a),LAKE_Y+(if (sin(a) < 0) 40f else 66f)*r*sin(a))
    }
    return Path().apply {
        moveTo(p[0].x,p[0].y)
        for (i in 0 until n) {
            val before = p[(i+n-1)%n]; val from = p[i]; val to = p[(i+1)%n]; val after = p[(i+2)%n]
            cubicTo(from.x+(to.x-before.x)/6,from.y+(to.y-before.y)/6,to.x-(after.x-from.x)/6,to.y-(after.y-from.y)/6,to.x,to.y)
        }
        close()
    }
}

internal class RidgeArt {
    private fun path(d: String) = PathParser().parsePathString(d).toPath()
    val back = path("M0 149 Q18 137 37 142 L53 140 L87 151 L120 147 L150 138 L166 139 L185 128 L192 129 L215 106 L223 110 L244 91 L252 94 L260 87 L277 94 L284 93 L304 103 L323 91 L348 99 L390 77 V200 H0Z")
    val middle = path("M0 152 L14 148 L58 158 L76 156 L100 160 L126 154 L134 155 L164 145 L177 147 L191 140 L213 137 L241 117 L249 116 L271 100 L278 104 L288 103 L308 113 L326 112 L343 101 L366 88 L374 90 L390 80 V200 H0Z")
    val rock = path("M390 59 L376 65 L366 77 L359 75 L338 96 L329 99 L315 113 L308 112 L291 121 L258 128 L248 127 L221 139 L193 148 L170 154 L157 159 L140 200 H390Z")
    val ground = path("M0 161 Q60 157 130 161 T270 164 T390 166 V278 H0Z")
    val shore = path("M390 114 L364 127 L340 132 L331 138 L299 143 L287 150 L250 153 L228 160 L205 164 L185 169 L150 173 Q290 180 390 176 Z")
    val stream = path("M326 188 C318 198 300 196 288 203 C272 212 250 206 $LAKE_X $LAKE_Y")
    val rings = listOf(1f,.8f,.6f,.4f).map { it to shoreline(it.pow(.62f)) }
    val pine = path("M0 -1 L-0.08 -0.65 L-0.046 -0.67 L-0.14 -0.40 L-0.083 -0.43 L-0.19 -0.13 L-0.11 -0.17 L-0.23 0 H0.23 L0.11 -0.17 L0.19 -0.13 L0.083 -0.43 L0.14 -0.40 L0.046 -0.67 L0.08 -0.65 Z")
    val bird = path("M-6 -1 Q-2 -1 0 2 Q2 -2 6 -2")
    val hull = path("M-15 0 H15 Q12 8 6 8 H-7 Q-12 8 -15 0Z")
    val sail = path("M1 -27 V-3 H17 Q14 -17 1 -27Z")
    val jib = path("M-2 -21 V-3 H-12 Q-10 -14 -2 -21Z")
    // The falling water, 47 high, wider at the foot.
    val fall = path("M-5 0 C-5 19 -9 28 -10 47 H10 C9 28 5 19 5 0Z")
    val core = path("M-2.6 0 C-2.6 19 -5 28 -6 47 H6 C5 28 2.6 19 2.6 0Z")
    val cloud = Path().apply {
        addOval(Rect(0f,14f,40f,38f)); addOval(Rect(18f,2f,58f,38f)); addOval(Rect(44f,9f,82f,38f))
        addOval(Rect(66f,17f,100f,38f)); addRect(Rect(18f,24f,84f,38f))
    }
    val bolt = path("M8 0 L0 17 H6 L2 33 L15 12 H8 L13 0Z")
    private val rng = Random(124)
    val stars = List(46) { Offset(130f+rng.nextFloat()*258, rng.nextFloat()*92) }
    val trees = List(84) { i ->
        val x = 222f + 2*i
        val y = 164f-(x-222)*.21f-((x-334).coerceAtLeast(0f)*.26f)
        Triple(x,y, (5+rng.nextFloat()*26)*((x-200)/200f))
    }
    // x, phase, speed and size of each drop or flake, all 0..1
    val bits = List(110) { floatArrayOf(rng.nextFloat(),rng.nextFloat(),rng.nextFloat(),rng.nextFloat()) }
    // Pebbles and small puddles on the bare banks. The lake covers them as it grows.
    val pebbles = List(34) { floatArrayOf(8f+rng.nextFloat()*374f,190f+rng.nextFloat()*82f,1.3f+rng.nextFloat()*2.6f,rng.nextFloat()) }
    val puddles = listOf(floatArrayOf(78f,214f,17f),floatArrayOf(318f,243f,21f),floatArrayOf(132f,256f,13f),floatArrayOf(52f,247f,9f))
    val pools = listOf(floatArrayOf(232f,226f,19f),floatArrayOf(318f,243f,21f),floatArrayOf(70f,246f,14f),floatArrayOf(176f,250f,11f))
    val glints = List(10) { i -> Triple(20f+(i*97%280),182f+9f*i,14f+i*13%26) }
}

// What the home page shows. The user picks one in the settings.
enum class Landscape(val title: Int,val note: Int) {
    LAKE(R.string.theme_lake,R.string.theme_lake_note), TIDE(R.string.theme_tide,R.string.theme_tide_note)
}

// Set in tests to draw one fixed moment.
internal val LocalSkyTime = compositionLocalOf<Float?> { null }

// Seconds of animation. Runs only while the page is in front, at about 30 frames a second, and
// stands still in power saving mode or when the user turned animations off.
@Composable
private fun skyTime(moving: Boolean): FloatState {
    val fixed = LocalSkyTime.current
    val time = remember(fixed) { mutableFloatStateOf(fixed ?: 2f) }
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    LaunchedEffect(moving,fixed,owner) {
        if (!moving || fixed != null) return@LaunchedEffect
        val power = context.getSystemService(android.os.PowerManager::class.java)
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            fun still() = !android.animation.ValueAnimator.areAnimatorsEnabled() || power?.isPowerSaveMode == true
            var last = 0L
            var step = 0
            while (true) {
                // Power saving can be switched on from the quick panel while this page is open.
                if (step++ % 30 == 0) while (still()) delay(1000)
                // Rest first, then step on a screen refresh, so the steps are even.
                delay(25)
                withFrameMillis { now ->
                    time.floatValue += (now-last).coerceIn(0,100)/1000f
                    last = now
                }
            }
        }
    }
    return time
}

private fun wrap(v: Float, span: Float) = ((v % span) + span) % span

internal class Scene(val sky: List<Color>,val hill: List<Color>,val water: List<Color>,val sand: List<Color>,val ground: Color)
private fun colors(vararg v: Long) = v.map { Color(it) }

// The dark theme keeps the hour of the day but takes the glare out of it.
private fun palette(day: Daylight,soft: Boolean,plugged: Boolean,sky: Sky?,gloom: Float): Scene {
    val night = if (soft) 1f else day.night
    val dim = day.blend { if (it == Phase.EVENING) Color(.52f,.40f,.48f) else Color(.28f,.42f,.56f) }
    fun quiet(c: Color,n: Color) = if (!soft || day.night == 1f) c else
        lerp(c,lerp(Color(c.red*dim.red,c.green*dim.green,c.blue*dim.blue),n,.14f),1f-day.night)
    fun row(pick: (Phase) -> List<Color>) = pick(Phase.NIGHT).mapIndexed { i,n -> quiet(day.blend { pick(it)[i] },n) }
    var air = row { it.sky }
    var hill = row { it.hill }
    // Greener water while a charger is connected. Less in the evening: green on orange turns grey.
    val green = .4f-.3f*((if (day.from == Phase.EVENING) 1f-day.mix else 0f)+(if (day.to == Phase.EVENING) day.mix else 0f))
    var water = row { it.water }.mapIndexed { i,c ->
        if (plugged) lerp(c,lerp(listOf(Color(0xFFD9F3EC),Color(0xFF6FD0C4),Color(0xFF2A9DA5))[i],listOf(Color(0xFF5FC7BC),Color(0xFF2A7F93),Color(0xFF123F5C))[i],night),green) else c }
    val tint = day.blend { it.tint }
    var sand = colors(0xFFF9F0DB,0xFFF2E4C8,0xFFE9D5B3,0xFFDDC4A0,0xFFCDB18F).zip(colors(0xFF4F5370,0xFF464A66,0xFF3D415C,0xFF343852,0xFF2B2F47)) { d,n ->
        lerp(Color(d.red*tint.red,d.green*tint.green,d.blue*tint.blue),n,night*.92f) }
    val grey = colors(0xFFBFC9D6,0xFFD3DAE2,0xFFE2E6EA,0xFFAEB9C4,0xFF8E9BA9,0xFF6F7E8E,0xFF44546A)
        .zip(colors(0xFF1A212D,0xFF2E3846,0xFF566271,0xFF3D4856,0xFF333D4A,0xFF29323E,0xFF18202B)) { d,n -> lerp(d,n,night) }
    if (gloom > 0f) {
        air = air.mapIndexed { i,c -> lerp(c,grey[i],gloom) }
        hill = hill.mapIndexed { i,c -> lerp(c,grey[i+3],gloom) }
        water = water.mapIndexed { i,c -> lerp(c,grey[listOf(2,4,5)[i]],gloom*.75f) }
        sand = sand.mapIndexed { i,c -> lerp(c,grey[listOf(2,2,3,3,4)[i]],gloom*.45f) }
    }
    if (sky != Sky.SNOW) return Scene(air,hill,water,sand,hill[3])
    val dark = night > .5f
    val snow = if (dark) Color(0xFFB4C3DA) else Color.White
    val ground = lerp(hill[3],snow,if (dark) .35f else .6f)
    return Scene(air,hill.mapIndexed { i,c -> if (i == 3) c else lerp(c,snow,if (dark) .42f-.08f*i else .72f-.12f*i) },
        water,sand.mapIndexed { i,c -> lerp(c,snow,(if (dark) .35f else .75f)-.07f*i) },ground)
}

private inline fun DrawScope.board(crossinline draw: DrawScope.() -> Unit) =
    scale(size.width/LAKE_W,size.height/LAKE_H,Offset.Zero) { draw() }
// For things that must keep their shape on a wide screen. Placed on the artboard, scaled evenly.
internal inline fun DrawScope.upright(x: Float,y: Float,k: Float = 1f,crossinline draw: DrawScope.() -> Unit) {
    val sx = size.width/LAKE_W
    val sy = size.height/LAKE_H
    val u = minOf(sx,sy)*k
    withTransform({ translate(x*sx,y*sy); scale(u,u,Offset.Zero) }) { draw() }
}

// One moment of the landscape. The home page draws it layer by layer, the widget as one still picture.
// edge: where the picture is cut off on the right. The sun and the moon stay clear of it.
internal class Scenery(val art: RidgeArt,val look: Landscape,val day: Daylight,val soft: Boolean,val scene: Scene,val level: Float,
    val stream: Float = 0f,val sky: Sky? = null,val strength: Int = 0,lift: Float = 1f,val lake: Path = shoreline(lakeSize(level)),edge: Float = LAKE_W) {
    val dark = soft || day.dark
    private val spread = lakeSize(level)
    private val ink = scene.hill[3]
    private val open = sky == null || sky == Sky.CLEAR || sky == Sky.PARTLY
    // How much of the sun or moon is still seen.
    private val shine = when {
        open -> 1f
        sky == Sky.FOG -> .45f
        sky == Sky.SNOW || sky == Sky.CLOUDY -> .25f
        else -> 0f
    }
    val stars = if (open) day.stars else 0f
    // The sun rises behind the far hills, stands highest at noon and goes down further right. It is
    // orange while low. The moon takes the same way at night.
    private val up = day.sun in -.12f..1.12f
    private val way = if (up) day.sun else day.moon
    private val height = sin(PI.toFloat()*way.coerceIn(0f,1f))
    private val sunk = maxOf(-way,way-1f,0f)
    private val orb = Offset((if (up) 246f+76f*way.coerceIn(0f,1f) else 262f+64f*way.coerceIn(0f,1f)).coerceAtMost(edge-38f),104f-(if (up) 62f else 58f)*lift*height.pow(.8f)+650f*sunk)
    private val light = if (up) lerp(Color(0xFFFF7D45),Color(0xFFFFFADE),(height*1.7f).coerceAtMost(1f)).let { if (soft) lerp(it,Color(0xFFE8D9B8),.35f) else it }
        else Color(0xFFE3F7FF)
    // Without the disc, its glow still marks the place for a while.
    private val seen = if (up) (1f-sunk*7f).coerceIn(0f,1f) else day.stars

    fun DrawScope.heavens() {
        drawRect(Brush.verticalGradient(scene.sky,endY = this.size.height*.66f))
        if (stars > 0f) art.stars.forEachIndexed { i,p ->
            upright(p.x,p.y) { drawCircle(Color.White.copy(alpha = (.38f+(i%4)*.15f)*stars),.5f+i%3*.28f,Offset.Zero) }
        }
        if (shine > 0f) upright(orb.x,orb.y.coerceAtMost(112f)) {
            val wide = if (up) 74f+30f*(1f-height) else 62f
            drawCircle(Brush.radialGradient(listOf(light.copy(alpha = (if (!up) .30f else if (soft) .42f else .66f)*shine*seen),
                light.copy(alpha = 0f)),Offset.Zero,wide),wide,Offset.Zero)
        }
        if (shine > 0f && orb.y < 140f) upright(orb.x,orb.y) {
            val a = if (up) shine else shine*seen
            val r = if (up) 23f else 18f
            drawCircle(light.copy(alpha=.13f*a),r*1.35f,Offset.Zero)
            drawCircle(light.copy(alpha=a),r,Offset.Zero)
            if (!up) scale(.78f,.78f,Offset.Zero) { for ((x,y,r) in listOf(Triple(-8f,8f,3.7f),Triple(3f,13f,2.1f),Triple(7f,-7f,2.8f)))
                drawCircle(Color(0xFFCCDBF4).copy(alpha=a),r,Offset(x,y)) }
        }
        if (!dark && sky == null) birds(art,ink,0f)
    }
    fun DrawScope.air(t: Float) {
        if (stars > 0f) art.stars.forEachIndexed { i,p ->
            if (i%3 == 0) upright(p.x,p.y) { drawCircle(Color.White.copy(alpha=.8f*stars*(.5f+.5f*sin(t*1.3f+i))),1.3f,Offset.Zero) }
        }
        if (sky == null) return
        if (sky == Sky.CLEAR && orb.y < 112f) {
            val beat = .5f + .5f*sin(t*.9f)
            upright(orb.x,orb.y) { drawCircle(light.copy(alpha=((if (dark) .05f else .16f)+.08f*beat)*seen),(if (up) 23f else 18f)*(1.5f+.35f*beat),Offset.Zero) }
        }
        if (open && !dark) birds(art,ink,t)
        val count = when (sky) { Sky.CLEAR -> 0; Sky.PARTLY -> 3; Sky.FOG -> 2; else -> 6 }
        val tint = when {
            sky == Sky.PARTLY -> if (dark) Color(0xFF8E9DBB) else Color.White
            sky == Sky.THUNDER -> if (dark) Color(0xFF3A4454) else Color(0xFF8793A3)
            dark -> Color(0xFF56637A)
            sky == Sky.RAIN -> Color(0xFF9AA7B6)
            else -> Color(0xFFF4F6F9)
        }
        for (i in 0 until count)
            upright(wrap(150f+i*97f+t*(2.2f+.5f*i)+150f,540f)-150f,14f+(i*29%47),1.5f-.17f*i) { drawPath(art.cloud,tint.copy(alpha=.95f)) }
        if (sky == Sky.THUNDER) {
            // One soft flash every seven seconds, far below anything that could bother the eyes.
            val f = t % 7f
            if (f < .9f) drawRect(Color.White.copy(alpha=(if (dark) .16f else .3f)*(1f-f/.9f)))
            if (f < .3f) upright(258f,58f,1.5f) { drawPath(art.bolt,Color(0xFFFFE9A0)) }
        }
    }
    fun DrawScope.land() {
        board {
            drawPath(art.back,scene.hill[0])
            drawPath(art.middle,scene.hill[1])
            drawPath(art.rock,scene.hill[2])
            // Behind the words. The banks or the sea below are drawn over its lower edge.
            val veil = if (dark) Color(0xFF191D3D) else Color(0xFFFAF9FF)
            drawRect(Brush.horizontalGradient(listOf(veil.copy(alpha=.63f),veil.copy(alpha=0f)),endX=242f),size=Size(LAKE_W,170f))
            if (look == Landscape.TIDE) shoreScene(art,scene,level,stream,dark,ink,light,orb.x,if (open) seen else 0f)
            else {
                drawPath(art.ground,scene.sand[0])
                drawPath(art.shore,scene.ground)
            }
        }
        art.trees.forEach { (x,y,h) -> upright(x,y+3,h) { drawPath(art.pine,ink) } }
        if (look == Landscape.LAKE) board {
            art.rings.forEachIndexed { i,(share,path) -> if (share > level) drawPath(path,scene.sand[i+1]) }
            for ((x,y,r,v) in art.pebbles) {
                val c = if (v < .5f) lerp(scene.sand[0],Color.White,if (dark) .16f else .7f) else lerp(scene.sand[4],ink,.22f)
                drawOval(c.copy(alpha=.8f),Offset(x-r,y-r*.55f),Size(r*2,r*1.1f))
            }
            for ((x,y,r) in art.puddles) {
                // Gone before the shore touches it, so the edge of the lake stays clean.
                val wet = ((arrival(x,y)-spread-.09f)/.08f).coerceIn(0f,1f)
                if (wet == 0f) continue
                drawOval(scene.sand[4].copy(alpha=.6f*wet),Offset(x-r-1.5f,y-r*.26f-1f),Size(r*2+3f,r*.52f+2f))
                drawOval(scene.water[1].copy(alpha=wet),Offset(x-r,y-r*.26f),Size(r*2,r*.52f))
            }
            // The brook that leads from the waterfall to whatever is left of the lake.
            if (stream > 0f) {
                drawPath(art.stream,Color.White.copy(alpha=(if (dark) .28f else .75f)*stream),style=Stroke(9f,cap=StrokeCap.Round))
                drawPath(art.stream,scene.water[1].copy(alpha=stream),style=Stroke(6.5f,cap=StrokeCap.Round))
            }
            val foam = Color.White.copy(alpha=if (dark) .28f else .75f)
            if (spread < 1.2f) drawPath(lake,foam,style=Stroke(3.4f))
            val area = lake.getBounds()
            drawPath(lake,Brush.verticalGradient(scene.water,area.top,area.bottom))
            clipPath(lake) {
                for ((x,y,w) in art.glints) drawLine(Color.White.copy(alpha=if (dark) .22f else .5f),Offset(x,y),Offset(x+w,y),1.3f,StrokeCap.Round)
                if (open && seen > 0f) listOf(Triple(40f,186f,.95f),Triple(28f,193f,.85f),Triple(46f,201f,.75f),Triple(24f,210f,.65f),Triple(34f,221f,.5f))
                    .forEachIndexed { i,(w,y,a) ->
                        val x = orb.x-w/2+listOf(0,5,-6,4,-3)[i]
                        drawLine(light.copy(alpha=a*seen),Offset(x,y),Offset(x+w,y),2f,StrokeCap.Round)
                    }
            }
        }
    }
    // Everything that moves on the water.
    fun DrawScope.afloat(t: Float) {
        if (look == Landscape.TIDE) {
            if (stream > 0f) board { rollers(art,scene,level,stream,dark,t) }
            if (sky == Sky.RAIN || sky == Sky.THUNDER) for (i in 0 until 5+strength*2) {
                val age = wrap(t*.8f+i*.37f,1f)
                val a = i*2.4f+floor(t*.8f+i*.37f)
                val x = 150f+140f*cos(a)
                // Between the shadow of the wooded shore and the edge of the sea.
                val y = 183f+(tideLine(x,level)-191f)*(.5f+.5f*sin(a*1.7f))
                if (y > 183f) upright(x,y) {
                    drawOval(Color.White.copy(alpha=.8f*(1f-age)),Offset(-2f-7f*age,-.6f-2.1f*age),Size(4f+14f*age,1.2f+4.2f*age),style=Stroke(1.1f))
                }
            }
            anchored(art,scene,level,stream,dark,ink,t)
        } else {
            if (sky == Sky.RAIN || sky == Sky.THUNDER) for (i in 0 until 5+strength*2) {
                val age = wrap(t*.8f+i*.37f,1f)
                val a = i*2.4f+floor(t*.8f+i*.37f)
                upright(LAKE_X+190f*spread.coerceAtMost(.9f)*.8f*cos(a),LAKE_Y+6f+34f*spread.coerceAtMost(1f)*.7f*sin(a*1.7f)) {
                    drawOval(Color.White.copy(alpha=.8f*(1f-age)),Offset(-2f-7f*age,-.6f-2.1f*age),Size(4f+14f*age,1.2f+4.2f*age),style=Stroke(1.1f))
                }
            }
            val afloat = ((level-.2f)/.08f).coerceIn(0f,1f)
            if (afloat > 0f) upright(196f-78f*((level-.3f)/.25f).coerceIn(0f,1f),226f+sin(t*1.2f)*.8f,.9f*afloat) {
                rotate(sin(t*.9f)*1.6f,Offset.Zero) {
                    drawPath(art.hull,if (dark) Color(0xFFC9D3EA) else ink)
                    drawPath(art.sail,Color.White)
                    drawPath(art.jib,Color(0xFFFFB454))
                }
            }
            if (stream > 0f) upright(326f,143f) {
                val k = .5f+.7f*stream
                val mist = lerp(Color.White,scene.water[1],.22f)
                for (i in 0..2) {
                    val age = wrap(t*.45f+i/3f,1f)
                    val r = 10f+34f*age*k
                    drawOval(Color.White.copy(alpha=.8f*(1f-age)*stream),Offset(-r,50f-r*.24f),Size(r*2,r*.48f),style=Stroke(1.5f))
                }
                scale(k,1f,Offset.Zero) {
                    drawPath(art.fall,mist)
                    drawPath(art.core,Color.White)
                    val dash = PathEffect.dashPathEffect(floatArrayOf(11f,7f),-t*46f)
                    for ((x,top) in listOf(-3f to 6f,1f to 2f,4f to 9f))
                        drawLine(lerp(mist,scene.water[1],.6f),Offset(x,top),Offset(x*1.5f,42f),1.2f,StrokeCap.Round,dash)
                    drawOval(mist,Offset(-6f,-2.2f),Size(12f,4.4f))
                }
                for ((i,f) in listOf(floatArrayOf(-11f,47f,4f),floatArrayOf(-5f,49f,5f),floatArrayOf(2f,49f,5.5f),floatArrayOf(8f,48f,4.5f),floatArrayOf(13f,47f,3f)).withIndex())
                    drawCircle(Color.White.copy(alpha=.92f),f[2]*(.88f+.12f*sin(t*5f+i*1.9f)),Offset(f[0]*k,f[1]))
            }
        }
    }
    fun DrawScope.falling(t: Float) {
        board {
            when (sky) {
                Sky.FOG -> for (i in 0..5) {
                    val c = if (dark) Color(0xFF9FB0C4) else Color.White
                    val top = 70f+i*27f
                    val left = -60f+sin(t*.22f+i*1.7f)*46f+i%2*90f
                    // A round glow stretched sideways, so the bank of fog has no edge.
                    translate(left+215f,top+18f) { scale(9f,1f,Offset.Zero) {
                        drawCircle(Brush.radialGradient(listOf(c.copy(alpha=if (dark) .42f else .75f),c.copy(alpha=0f)),
                            Offset.Zero,27f),27f,Offset.Zero)
                    } }
                }
                Sky.SNOW -> for (i in 0 until 48+strength*30) {
                    val (x0,p,v,s) = art.bits[i]
                    val y = wrap(p*294f+t*(11f+v*13f),294f)-8f
                    val x = wrap(x0*400f+sin(t*.8f+i)*7f+t*3f,400f)-5f
                    drawCircle((if (dark) Color(0xFFE8F1FF) else Color.White).copy(alpha=.95f),1.1f+s*1.5f,Offset(x,y))
                }
                else -> for (i in 0 until 48+strength*30) {
                    val (x0,p,v,s) = art.bits[i]
                    val y = wrap(p*308f+t*(150f+v*90f),308f)-18f
                    val x = wrap(x0*430f-y*.2f,430f)-20f
                    val n = 8f+s*7f
                    drawLine((if (dark) Color(0xFFC3DAF6) else Color(0xFF4C6A8C)).copy(alpha=.28f+s*.3f),
                        Offset(x,y),Offset(x-n*.2f,y+n),1.15f,StrokeCap.Round)
                }
            }
        }
    }
}

// Still layers and moving layers are separate, so a frame only redraws the moving ones.
// flow is how strongly the waterfall runs, 0 when nothing goes into the battery.
// calm: the picture follows a finger and shows the past, so nothing else moves.
@Composable
internal fun Horizon(fraction: Float,plugged: Boolean,modifier: Modifier,weather: Weather? = null,flow: Float = 0f,calm: Boolean = false,hour: Daylight? = null,look: Landscape = Landscape.LAKE) {
    val art = remember { RidgeArt() }
    val soft = MaterialTheme.colorScheme.background.luminance() < .3f
    val day = hour ?: Daylight.of(if (soft) Phase.NIGHT else Phase.AFTERNOON)
    val level by animateFloatAsState(fraction.coerceIn(0f,1f),tween(if (calm) 140 else 900),label = "lake")
    val stream by animateFloatAsState(flow.coerceIn(0f,1f),tween(1200),label = "stream")
    val sky = weather?.sky
    val strength = weather?.strength ?: 0
    val time = skyTime(!calm && (sky != null || flow > 0f || day.stars > 0f))
    val gloom = when (sky) {
        null, Sky.CLEAR -> 0f
        Sky.PARTLY -> .08f
        Sky.SNOW -> .5f
        Sky.CLOUDY -> .55f
        Sky.FOG -> .6f
        Sky.RAIN -> .6f + strength*.08f
        Sky.THUNDER -> .8f
    }
    val scene = remember(day,soft,plugged,sky,gloom) { palette(day,soft,plugged,sky,gloom) }
    // The weather is written in the top corner, so the sun and the moon then stay below it.
    val lift by animateFloatAsState(if (sky != null) .55f else 1f,tween(900),label = "lift")
    val size = lakeSize(level)
    val lake = remember(size) { shoreline(size) }
    val view = Scenery(art,look,day,soft,scene,level,stream,sky,strength,lift,lake)
    val layer = Modifier.fillMaxSize().graphicsLayer {}
    Box(modifier.clipToBounds()) {
        Canvas(layer) { with(view) { heavens() } }
        if (sky != null || view.stars > 0f) Canvas(layer) { with(view) { air(time.floatValue) } }
        Canvas(layer) { with(view) { land() } }
        Canvas(layer) { with(view) { afloat(time.floatValue) } }
        if (sky == Sky.FOG || sky == Sky.RAIN || sky == Sky.THUNDER || sky == Sky.SNOW) Canvas(layer) { with(view) { falling(time.floatValue) } }
    }
}

// For the home screen: the same picture without weather and at rest, as wide as it takes to fill w x h.
internal fun DrawScope.still(look: Landscape,day: Daylight,soft: Boolean,level: Float,plugged: Boolean,flow: Float,edge: Float) =
    with(Scenery(RidgeArt(),look,day,soft,palette(day,soft,plugged,null,0f),level,flow,edge = edge)) {
        heavens(); air(2f); land(); afloat(2f)
    }

private fun DrawScope.birds(art: RidgeArt, ink: Color, t: Float) =
    listOf(229f to 66f,246f to 58f,254f to 70f).forEachIndexed { i,(x0,y0) ->
        val x = if (t == 0f) x0 else wrap(x0+t*3.2f+20f,430f)-20f
        val y = if (t == 0f) y0 else y0+sin(t*1.1f+i*2.1f)*1.8f
        upright(x,y) { drawPath(art.bird,ink.copy(alpha=.66f),style=Stroke(1.35f,cap=StrokeCap.Round)) }
    }
