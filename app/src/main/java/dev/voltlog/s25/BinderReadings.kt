package dev.voltlog.s25

import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import org.json.JSONObject
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Optional second transport for builds on which Shizuku has permission, but cannot
 * start a UserService. Only two pre-defined read operations can be requested.
 * Like the normal path it requires a live, authorized ADB-mode Shizuku.
 */
internal class BinderReadings : IReadings.Stub() {
    private fun <T> dump(usage: Boolean, parse: (Sequence<String>) -> T): T {
        check(Shizuku.pingBinder() && Shizuku.getUid() == 2000 &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED)
        val service = if (usage) "batterystats" else "battery"
        val args = if (usage) arrayOf("-c","--charged") else emptyArray()
        val original = synchronized(SystemServiceHelper::class.java) {
            requireNotNull(SystemServiceHelper.getSystemService(service))
        }
        val remote = ShizukuBinderWrapper(original)
        val (input,output) = ParcelFileDescriptor.createPipe()
        // Drain concurrently so large checkin outputs never fill the pipe and block system_server.
        val response = FutureTask {
            ParcelFileDescriptor.AutoCloseInputStream(input).bufferedReader().useLines(parse)
        }
        val request = FutureTask {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeFileDescriptor(output.fileDescriptor)
                data.writeStringArray(args)
                check(remote.transact(IBinder.DUMP_TRANSACTION,data,reply,0))
                if (reply.dataAvail() > 0) reply.readException()
            } finally {
                data.recycle()
                reply.recycle()
                output.close()
            }
        }
        try {
            thread(isDaemon = true,name = "VoltLog-reader") { response.run() }
            thread(isDaemon = true,name = "VoltLog-request") { request.run() }
            request.get(if (usage) 18L else 7L,TimeUnit.SECONDS)
            return response.get(4L,TimeUnit.SECONDS)
        } finally {
            runCatching { output.close() }
            runCatching { input.close() }
            request.cancel(true)
            response.cancel(true)
        }
    }
    override fun battery(): String = dump(false) { lines ->
        lines.joinToString("\n").also { check(it.isNotBlank() && it.length < 300000) }
    }
    override fun usage(): String {
        val stats = dump(true,UsageParser::parse)
        return JSONObject().put("epoch",stats.since).put("apps",stats.apps.toJson()).toString()
    }
    // The fallback can still get explicit SOH lines in the dump. No platform-private transactions.
    override fun stateOfHealth(): Int = Int.MIN_VALUE
    override fun destroy() = Unit
}
