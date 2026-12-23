package dev.voltlog.s25

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class BrandTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun draw(d: android.graphics.drawable.Drawable,name: String,back: Int = 0): Bitmap {
        val b = Bitmap.createBitmap(432,432,Bitmap.Config.ARGB_8888)
        val c = Canvas(b); if (back != 0) c.drawColor(back)
        d.setBounds(0,0,432,432); d.draw(c)
        System.getenv("VOLTLOG_TEST_SHOTS")?.let { dir ->
            java.io.File(dir).mkdirs()
            java.io.File(dir,"$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
        return b
    }

    @Test fun launcherShowsTheNewName() =
        assertEquals("Voltrise",context.applicationInfo.loadLabel(context.packageManager).toString())

    @Test fun iconIsALakeWithAWhiteBoltAndAThemedLayer() {
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        val b = draw(icon,"icon")
        assertEquals("the bolt",Color.WHITE,b.getPixel(216,216))
        assertTrue("light around the lake",Color.luminance(b.getPixel(216,400)) > .8f)
        val above = b.getPixel(110,150); val below = b.getPixel(216,370)
        assertTrue("light water above, deep water below",Color.green(above) > Color.blue(above) && Color.blue(below) > Color.green(below))
        val mono = draw(icon.monochrome!!,"icon-mono",Color.DKGRAY)
        assertEquals("the bolt is left out",Color.DKGRAY,mono.getPixel(216,216))
        assertEquals(Color.WHITE,mono.getPixel(130,216))
        assertEquals(Color.DKGRAY,mono.getPixel(216,400))
    }
}
