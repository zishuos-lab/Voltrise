package dev.voltlog.s25

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import kotlin.math.*

// The second theme of the home page: a beach. Charging brings the tide in, using the battery lets it
// go out. Sky, hills, trees and boat are the ones of the lake.
private const val SKYLINE = 158f
private val BOAT = Offset(118f,207f)

// Where the sea ends at x, for a level from 0 to 1.
internal fun tideLine(x: Float,level: Float) =
    184f+80f*level.coerceIn(0f,1f).pow(1.08f)-30f*(x/LAKE_W-.5f)+4.5f*sin(x/58f+.9f)+2f*sin(x/23f+level*5f)
// 0 while the boat floats, 1 when it lies on the sand.
internal fun aground(level: Float) = 1f-((tideLine(BOAT.x,level)-BOAT.y-1f)/6f).coerceIn(0f,1f)

private inline fun edge(path: Path,f: (Float) -> Float) = path.apply {
    moveTo(-5f,f(-5f))
    for (i in 1..80) lineTo(-5f+5f*i,f(-5f+5f*i))
}
private inline fun line(f: (Float) -> Float) = edge(Path(),f)
// Everything between two edges.
private inline fun band(top: (Float) -> Float,low: (Float) -> Float) = line(top).apply {
    for (i in 80 downTo 0) lineTo(-5f+5f*i,low(-5f+5f*i))
    close()
}

// The parts that stand still. flow: how strongly the sea is coming in, 0 when nothing is charged.
internal fun DrawScope.shoreScene(art: RidgeArt,scene: Scene,level: Float,flow: Float,dark: Boolean,ink: Color,light: Color,orbX: Float,seen: Float) {
    val water = scene.water
    val shore = { x: Float -> tideLine(x,level) }
    drawRect(scene.sand[0],Offset(0f,SKYLINE),Size(LAKE_W,LAKE_H-SKYLINE))
    // A darker step for every 20 % the sea has left behind.
    listOf(1f,.8f,.6f,.4f).forEachIndexed { i,s ->
        if (s > level) drawPath(band({ SKYLINE },{ x -> tideLine(x,s) }),scene.sand[i+1])
    }
    for ((x,y,r,v) in art.pebbles) {
        val bare = ((y-shore(x)-6f)/5f).coerceIn(0f,1f)
        val c = if (v < .5f) lerp(scene.sand[0],Color.White,if (dark) .16f else .7f) else lerp(scene.sand[4],ink,.22f)
        if (bare > 0f) drawOval(c.copy(alpha=.8f*bare),Offset(x-r,y-r*.55f),Size(r*2,r*1.1f))
    }
    for ((x,y,r) in art.pools) {
        val wet = ((y-r*.3f-shore(x)-14f)/6f).coerceIn(0f,1f)
        if (wet == 0f) continue
        drawOval(scene.sand[4].copy(alpha=.6f*wet),Offset(x-r-1.5f,y-r*.26f-1f),Size(r*2+3f,r*.52f+2f))
        drawOval(water[1].copy(alpha=wet),Offset(x-r,y-r*.26f),Size(r*2,r*.52f))
    }
    // The sand is still wet where the sea just was.
    if (flow < 1f) drawPath(band(shore) { x -> shore(x)+9f },lerp(scene.sand[4],ink,.12f).copy(alpha=.9f*(1f-flow)))
    val sea = band({ SKYLINE },shore)
    val low = tideLine(195f,level)+8f
    drawPath(sea,Brush.verticalGradient(0f to lerp(water[1],water[2],.35f),.4f to lerp(water[1],water[2],.7f),
        .75f to water[1],1f to lerp(water[1],water[0],.55f),startY=SKYLINE,endY=low))
    drawPath(line(shore),Color.White.copy(alpha=if (dark) .45f else .85f),style=Stroke(1.7f))
    clipPath(sea) {
        drawLine(Color.White.copy(alpha=if (dark) .12f else .35f),Offset(0f,SKYLINE),Offset(LAKE_W,SKYLINE),1.4f)
        val deep = low-8f-SKYLINE
        if (flow < 1f) for ((x,y,w) in art.glints) {
            val at = 166f+(y-182f)/81f*(deep-8f)
            drawLine(Color.White.copy(alpha=(if (dark) .22f else .45f)*(1f-flow)),Offset(x,at),Offset(x+w,at),1.2f,StrokeCap.Round)
        }
        if (seen > 0f) listOf(Triple(34f,163f,.95f),Triple(24f,169f,.85f),Triple(40f,176f,.75f),Triple(22f,184f,.6f),Triple(30f,194f,.45f))
            .forEachIndexed { i,(w,y,a) ->
                val x = orbX-w/2+listOf(0,5,-6,4,-3)[i]
                drawLine(light.copy(alpha=a*seen),Offset(x,y),Offset(x+w,y),2f,StrokeCap.Round)
            }
    }
    drawPath(art.shore,scene.ground)
}

// Rollers on their way to the beach, higher and more of them with a faster charger, and the thin sheet
// of water that runs up the sand.
internal fun DrawScope.rollers(art: RidgeArt,scene: Scene,level: Float,flow: Float,dark: Boolean,t: Float) {
    val shore = { x: Float -> tideLine(x,level) }
    val reach = (5f+7f*flow+(2f+2f*flow)*sin(t*1.1f))*flow.coerceAtMost(.2f)*5f
    val foam = { x: Float -> shore(x)+reach+2.6f*abs(sin(x/17f+.6f)) }
    val show = (flow*8f).coerceAtMost(1f)
    drawPath(band(foam) { x -> foam(x)+5f },scene.sand[4].copy(alpha=.45f*show))
    drawPath(band(shore,foam),lerp(scene.water[0],Color.White,if (dark) .05f else .3f).copy(alpha=.9f*show))
    drawPath(line(foam),Color.White.copy(alpha=(if (dark) .6f else .95f)*show),style=Stroke(2.6f,cap=StrokeCap.Round,join=StrokeJoin.Round))
    val n = 1+(1.6f*flow).roundToInt()
    clipPath(art.shore,ClipOp.Difference) { clipPath(band({ SKYLINE },shore)) {
        for (i in 0 until n) {
            val k = ((i+t*.22f)/n) % 1f
            val on = min(1f,k*3f)*min(1f,(1f-k)*8f)*show
            val high = 1f+3.2f*k*flow
            val crest = { x: Float -> SKYLINE+(shore(x)-SKYLINE)*(.18f+.70f*k.pow(1.35f))-high*abs(sin(x/(20f+18f*k)+i*1.7f)) }
            drawPath(band(crest) { x -> crest(x)+3f+9f*k },Color.White.copy(alpha=(if (dark) .10f else .24f)*on))
            drawPath(line(crest),Color.White.copy(alpha=(if (dark) .55f else .9f)*on),
                style=Stroke(.9f+2.4f*k*(.6f+.5f*flow),cap=StrokeCap.Round,join=StrokeJoin.Round))
        }
    } }
}

// The boat keeps its place. The sea lifts it, or leaves it lying on the sand.
internal fun DrawScope.anchored(art: RidgeArt,scene: Scene,level: Float,flow: Float,dark: Boolean,ink: Color,t: Float) {
    val dry = aground(level)
    upright(BOAT.x,BOAT.y+(1f-dry)*sin(t*1.2f)*(.8f+flow),.92f) {
        if (dry > 0f) drawOval(lerp(scene.sand[4],ink,.35f).copy(alpha=.55f*dry),Offset(-18f,6.2f),Size(38f,5.6f))
        rotate(dry*-13f+(1f-dry)*sin(t*.9f)*(1.6f+1.5f*flow),Offset.Zero) {
            drawPath(art.hull,if (dark) Color(0xFFC9D3EA) else ink)
            drawPath(art.sail,Color.White)
            drawPath(art.jib,Color(0xFFFFB454))
        }
    }
}
