package dev.voltlog.s25.watch

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.BatteryManager
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.WearableListenerService

private fun Context.level() = getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

// The answer is one byte, the level of the watch. Nothing is sent without a question from the phone.
class LevelService : WearableListenerService() {
    override fun onRequest(nodeId: String,path: String,request: ByteArray): Task<ByteArray>? {
        if (path != "/battery") return null
        val n = level()
        return Tasks.forResult(if (n in 0..100) byteArrayOf(n.toByte()) else ByteArray(0))
    }
}

// Only says that all is well. Opening it once after installing also lets Android start the service later.
class WatchActivity : Activity() {
    private lateinit var text: TextView
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        text = TextView(this).apply {
            gravity = Gravity.CENTER; textSize = 16f; setTextColor(Color.WHITE); setBackgroundColor(Color.BLACK)
            val side = resources.displayMetrics.widthPixels / 7
            setPadding(side,0,side,0)
        }
        setContentView(text)
    }
    override fun onResume() { super.onResume(); text.text = getString(R.string.ready,level()) }
}
