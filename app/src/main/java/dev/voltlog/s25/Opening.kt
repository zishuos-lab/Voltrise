package dev.voltlog.s25

import android.animation.ValueAnimator
import android.view.animation.AccelerateInterpolator
import android.view.animation.LinearInterpolator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import java.time.Instant

// How the app opens. The system shows the icon filling with water (drawable/opening.xml). Then the home page
// arrives in layers: the name first, the rest from top to bottom. The clock runs in milliseconds and stands at
// the end unless the app is opening, so that nothing stays hidden where the system shows no opening picture.
internal const val OPENING_MS = 1000f
private const val LAYER_MS = 320f
internal val LocalOpening = staticCompositionLocalOf<FloatState?> { null }

// When a layer begins: one that stands lower on the page comes later.
internal fun layerStart(y: Float,after: Float = 0f) = (110f+y.coerceAtLeast(0f)*.62f+after).coerceAtMost(OPENING_MS-LAYER_MS-60f)
internal fun layerShown(clock: Float,start: Float): Float {
    if (clock >= OPENING_MS) return 1f
    val left = 1f-((clock-start)/LAYER_MS).coerceIn(0f,1f)
    return 1f-left*left*left
}

// after: a little later than its place says. at: a fixed moment instead of the place.
@Composable
internal fun Modifier.layered(after: Float = 0f,at: Float? = null): Modifier {
    val clock = LocalOpening.current ?: return this
    val density = LocalDensity.current.density
    val top = remember { floatArrayOf(0f) }
    fun shown() = layerShown(clock.floatValue,at ?: layerStart(top[0],after))
    // Two layers: a half transparent layer that also moves is cut off at its old place.
    return onPlaced { top[0] = it.positionInWindow().y/density }
        .graphicsLayer { translationY = (1f-shown())*18.dp.toPx() }
        .graphicsLayer { alpha = shown() }
}

// The rest of the icon's second is waited for, then the picture grows a little and fades. Right after the
// process has started the first reading may be missing; building the page in the middle of the movement would make
// it halt, so there is a short wait for that too.
private const val READING_WAIT_MS = 400L
internal fun MainActivity.openInLayers(clock: MutableFloatState) = splashScreen.setOnExitAnimationListener { view ->
    if (!ValueAnimator.areAnimatorsEnabled()) { view.remove(); return@setOnExitAnimationListener }
    val begun = view.iconAnimationStart; val length = view.iconAnimationDuration
    val rest = if (begun == null || length == null) 0L else (length.toMillis()-(Instant.now().toEpochMilli()-begun.toEpochMilli())).coerceIn(0,1000)
    fun open(waited: Long) {
        if (app.enabled && app.live.value == null && waited < READING_WAIT_MS) { view.postDelayed({ open(waited+40) },40); return }
        clock.floatValue = 0f
        // The page is drawn empty once before the picture above it fades.
        view.postOnAnimation { view.postOnAnimation {
            view.iconView?.animate()?.scaleX(1.14f)?.scaleY(1.14f)?.setDuration(200)?.start()
            view.animate().alpha(0f).setDuration(200).setInterpolator(AccelerateInterpolator()).withEndAction { view.remove() }.start()
            ValueAnimator.ofFloat(0f,OPENING_MS).apply {
                duration = OPENING_MS.toLong(); startDelay = 60; interpolator = LinearInterpolator()
                addUpdateListener { clock.floatValue = it.animatedValue as Float }
            }.start()
        } }
    }
    view.postDelayed({ open(0) },rest)
}
