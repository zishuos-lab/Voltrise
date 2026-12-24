package dev.voltlog.s25

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// A watch tells its level only to its own maker's apps. Where Voltrise is on the watch too, the phone
// asks it over the link the two already have. The watch wakes for one answer and sleeps again.
internal data class WatchAnswer(val name: String,val level: Int)

internal fun watchLevel(answer: ByteArray?): Int? = answer?.takeIf { it.size == 1 }?.get(0)?.toInt()?.takeIf { it in 0..100 }

// The phone knows the same watch by two names. With one watch there is nothing to mix up.
internal fun withWatches(found: List<Found>,answers: List<WatchAnswer>): List<Found> {
    val open = answers.toMutableList()
    val silent = found.filter { it.shape == Shape.WATCH && it.level == null }
    val filled = found.map { f ->
        if (f !in silent) return@map f
        val a = open.firstOrNull { it.name == f.name } ?: open.singleOrNull()?.takeIf { silent.size == 1 } ?: return@map f
        open -= a
        f.copy(level = a.level)
    }
    return filled + open.map { Found(it.name,Shape.WATCH,it.level) }
}

internal class WatchReader(private val context: Context) {
    // Phones without Google's services, and watches of another kind, simply give no answer.
    suspend fun read(): List<WatchAnswer> = try {
        withTimeoutOrNull(LIMIT_MS) {
            val nodes = Wearable.getCapabilityClient(context).getCapability(ABILITY,CapabilityClient.FILTER_REACHABLE).result().nodes
            // Only a watch next to the phone, never one reached through the internet.
            nodes.filter { it.isNearby }.mapNotNull { n ->
                val bytes = try { Wearable.getMessageClient(context).sendRequest(n.id,PATH,ByteArray(0)).result() }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                watchLevel(bytes)?.let { WatchAnswer(n.displayName,it) }
            }
        }.orEmpty()
    } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }

    private suspend fun <T> Task<T>.result(): T = suspendCancellableCoroutine { c ->
        addOnCompleteListener { t ->
            val e = t.exception
            if (e != null) c.resumeWithException(e) else if (t.isCanceled) c.cancel() else c.resume(t.result)
        }
    }
    private companion object { const val ABILITY = "voltrise_battery"; const val PATH = "/battery"; const val LIMIT_MS = 8000L }
}
