package dev.voltlog.s25

const val POPUP_MS = 6_000L

// Decides when the short notification after plugging in appears. It waits for the charger type to
// settle, because the first second often reports another one, and it never appears on a locked phone.
class PlugPopup {
    enum class Step { NONE, SHOW, REFRESH, CLEAR }
    private var since: Long? = null // Plugged in, nothing shown yet.
    private var until = 0L          // On screen until then.
    private var lastPlugged: Long? = null
    private var lastName: String? = null
    val busy get() = since != null || until > 0
    fun left(now: Long) = (until - now).coerceAtLeast(1)

    fun next(now: Long, plugged: Boolean, connected: Boolean, name: String?, power: Boolean, visible: Boolean): Step {
        if (!plugged) {
            val shown = until > 0
            since = null
            until = 0
            return if (shown) Step.CLEAR else Step.NONE
        }
        if (connected) { since = now; until = 0 }
        val start = since
        if (start == null) {
            lastPlugged = now
            if (until == 0L) return Step.NONE
            if (now < until) return Step.REFRESH
            until = 0
            return Step.NONE
        }
        if (now - start > WAIT_MS) { // Locked all the time, or the type never settled.
            since = null
            lastName = null
            return Step.NONE
        }
        if (name == null || !visible || (!power && now - start < POWER_MS)) return Step.NONE
        // A loose plug connects again and again. Another charger is worth showing at once.
        val loose = name == lastName && lastPlugged?.let { start - it < LOOSE_MS } == true
        since = null
        lastPlugged = now
        lastName = name
        if (loose) return Step.NONE
        until = now + POPUP_MS
        return Step.SHOW
    }
    private companion object {
        const val WAIT_MS = 10_000L
        const val POWER_MS = 5_000L // Show it without the power if there is no reading by then.
        const val LOOSE_MS = 10_000L
    }
}
