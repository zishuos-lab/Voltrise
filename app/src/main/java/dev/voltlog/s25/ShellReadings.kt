package dev.voltlog.s25

import android.content.Context
import android.os.BatteryManager
import android.os.Process
import androidx.annotation.Keep
import org.json.JSONArray
import org.json.JSONObject
import kotlin.system.exitProcess

internal fun List<Drain>.toJson() = JSONArray().also { array ->
    forEach { array.put(JSONArray().put(it.uid).put(it.names).put(it.mah)) }
}
internal fun JSONArray.drains() = List(length()) { i ->
    getJSONArray(i).let { Drain(it.getInt(0), it.getString(1), it.getDouble(2)) }
}

// A separate process started by Shizuku. No interactive shell, arbitrary args, writes or root.
@Keep
class ShellReadings @JvmOverloads constructor(private val context: Context? = null) : IReadings.Stub() {
    private fun <T> read(usage: Boolean, parse: (Sequence<String>) -> T): T {
        check(Process.myUid() == 2000)
        val args = if (usage) listOf("/system/bin/dumpsys", "-t", "15", "batterystats", "-c", "--charged")
                   else listOf("/system/bin/dumpsys", "-t", "5", "battery")
        val child = ProcessBuilder(args).redirectErrorStream(true).start()
        return try {
            val value = child.inputStream.bufferedReader().useLines(parse)
            check(child.waitFor() == 0)
            value
        } finally { child.destroy() }
    }
    override fun battery(): String = read(false) { lines ->
        lines.joinToString("\n").also { require(it.length < 300000) }
    }
    override fun stateOfHealth(): Int = runCatching {
        check(Process.myUid() == 2000)
        context?.getSystemService(BatteryManager::class.java)?.getIntProperty(SOH_ID) ?: Int.MIN_VALUE
    }.getOrDefault(Int.MIN_VALUE)
    override fun usage(): String = runCatching {
        val v = read(true, UsageParser::parse)
        JSONObject().put("epoch", v.since).put("apps", v.apps.toJson()).toString()
            .also { require(it.length < 300000) }
    }.getOrElse { JSONObject().put("error", it.message ?: "refused by the system").toString() }
    override fun destroy() { exitProcess(0) }
}
