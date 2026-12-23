package dev.voltlog.s25

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import kotlinx.coroutines.*

// The phone's own weather app gives its data to no other app, but it offers a home screen widget
// that any app may show once the user agrees in the system's dialog. The widget is laid out off
// screen and the words on it are read, so the landscape agrees with the weather app.

// One piece of the widget: the name of the view, what it shows, what a screen reader would say.
internal data class Piece(val id: String, val text: String, val said: String)

internal object WidgetWords {
    private val condition = Regex("雷阵雨|雷暴|雷雨|雷电|雷|冻雨|雨夹雪|暴风雪|[小中大暴阵]雪|零星小雪|雪|" +
        "大?暴雨|零星阵雨|局部阵雨|强阵雨|小阵雨|[小中大阵]雨|毛毛雨|细雨|雨|" +
        "浓雾|薄雾|大雾|雾霾|雾|霾|沙尘暴|沙尘|浮尘|扬沙|" +
        "晴间多云|晴转多云|局部多云|部分多云|大部多云|多云间晴|多云转晴|大部晴朗|多云|阴天|阴|晴朗|晴天|晴|大风|有风")
    private val degrees = Regex("(-|−|零下)? ?(\\d{1,2}) ?(°|˚|º|℃|度)")

    // The closest scene for the phone's own words.
    fun code(name: String) = when {
        "雷" in name -> 95
        "冻雨" in name -> 66
        "雪" in name -> when { "暴" in name || "大" in name -> 75; "中" in name -> 73; else -> 71 }
        "雨" in name -> when {
            "暴" in name || "大" in name || "强" in name -> 65
            "中" in name || name == "雨" -> 63
            else -> 61
        }
        "雾" in name || "霾" in name || "尘" in name || "沙" in name -> 45
        "大部晴朗" in name -> 1
        "大部多云" in name || "阴" in name -> 3
        "多云" in name || "风" in name -> 2
        else -> 0
    }
    fun parse(pieces: List<Piece>, now: Long): Weather? {
        // The current values come first on the widget, forecasts after them.
        val order = pieces.sortedBy { if ("current" in it.id) 0 else if ("hourly" in it.id || "daily" in it.id) 2 else 1 }
        val words = order.flatMap { listOf(it.said,it.text) }.filter { it.isNotBlank() }
        // Long sentences such as "今晚可能有雨" are about later, so short labels are tried first.
        val name = (words.filter { it.length <= 6 } + words.filter { it.length in 7..30 && degrees.containsMatchIn(it) })
            .firstNotNullOfOrNull { condition.find(it)?.value } ?: return null
        val temp = words.firstNotNullOfOrNull { degrees.find(it) } ?: return null
        val n = temp.groupValues[2].toDouble()
        return Weather(code(name),if (temp.groupValues[1].isEmpty()) n else -n,now,name)
    }
    fun collect(v: View): List<Piece> {
        if (v.visibility != View.VISIBLE) return emptyList()
        val id = if (v.id == View.NO_ID) "" else runCatching { v.resources.getResourceEntryName(v.id) }.getOrDefault("")
        val own = Piece(id,(v as? TextView)?.text?.toString().orEmpty(),v.contentDescription?.toString().orEmpty())
        return (if (own.text.isEmpty() && own.said.isEmpty()) emptyList() else listOf(own)) +
            if (v is ViewGroup) (0 until v.childCount).flatMap { collect(v.getChildAt(it)) } else emptyList()
    }
    // For the log: numbers and weather words only, a place name is never written out.
    fun masked(p: Piece): String {
        fun m(s: String) = if (s.isEmpty()) "-" else "${s.length}:" + listOfNotNull(condition.find(s)?.value,degrees.find(s)?.value).joinToString(" ")
        return "${p.id} text=${m(p.text)} said=${m(p.said)}"
    }
}

class PhoneWeather(private val context: Context) {
    private val manager get() = AppWidgetManager.getInstance(context)
    private val host by lazy { AppWidgetHost(context,HOST) }
    private val options get() = Bundle().apply {
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,W)
        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH,W)
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,H)
        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,H)
        putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES,arrayListOf(android.util.SizeF(W.toFloat(),H.toFloat())))
    }
    fun available() = runCatching { manager.installedProviders.any { it.provider == SAMSUNG } }.getOrDefault(false)
    fun allocate() = host.allocateAppWidgetId()
    fun bind(id: Int) = runCatching { manager.bindAppWidgetIdIfAllowed(id,SAMSUNG,options) }.getOrDefault(false)
    fun bindIntent(id: Int) = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER,SAMSUNG)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS,options)
    fun drop(id: Int) { runCatching { host.deleteAppWidgetId(id) } }

    suspend fun read(id: Int, now: Long): Weather? = withContext(Dispatchers.Main) {
        val info = manager.getAppWidgetInfo(id) ?: return@withContext null
        host.startListening()
        try {
            val view = host.createView(context,id,info)
            val scale = context.resources.displayMetrics.density
            var pieces = emptyList<Piece>()
            val found = withTimeoutOrNull(6000) {
                var w: Weather? = null
                while (w == null) {
                    view.measure(View.MeasureSpec.makeMeasureSpec((W*scale).toInt(),View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec((H*scale).toInt(),View.MeasureSpec.EXACTLY))
                    view.layout(0,0,view.measuredWidth,view.measuredHeight)
                    pieces = WidgetWords.collect(view)
                    w = WidgetWords.parse(pieces,now)
                    if (w == null) delay(300)
                }
                w
            }
            // Off unless turned on with: setprop log.tag.VoltWidget DEBUG
            if (Log.isLoggable(TAG,Log.DEBUG)) {
                Log.d(TAG,"found=${found?.text} pieces=${pieces.size}")
                pieces.take(40).forEach { Log.d(TAG,WidgetWords.masked(it)) }
            }
            found
        } finally { host.stopListening() }
    }
    companion object {
        const val TAG = "VoltWidget"
        const val HOST = 0x564C
        private const val W = 340
        private const val H = 180
        val SAMSUNG = ComponentName("com.sec.android.daemonapp","com.sec.android.daemonapp.appwidget.WeatherAppWidget")
    }
}
