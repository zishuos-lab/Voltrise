package dev.voltlog.s25

import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private const val SHORT_GAP = 3_000L
private const val LONG_GAP = 10_000L

private fun neighbors(a: Session, b: Session) = a.last == b.start &&
    !a.interrupted && !b.interrupted && a.level == b.initial

// A pause between two rows of the same kind, during which the level did not move.
private fun pause(a: Session, gap: Session, b: Session): Long? {
    if (a.kind != b.kind || (gap.kind == 0) == (a.kind == 0)) return null
    if (!gap.closed || gap.initial != gap.level || !neighbors(a,gap) || !neighbors(gap,b)) return null
    return maxOf(gap.span,gap.last-gap.start).takeIf { gap.span >= 0 && gap.last >= gap.start }
}

private fun sameCharge(a: Session, gap: Session, b: Session): Boolean {
    val ms = pause(a,gap,b) ?: return false
    val old = a.spans.lastOrNull()?.signal
    val new = b.spans.firstOrNull()?.signal
    return when {
        // Multi-port chargers drop the line for a moment when they share out power again,
        // and may come back with another tier. Only a known change of supply splits here.
        ms <= SHORT_GAP -> old == null || new == null || old.plug == new.plug
        ms <= LONG_GAP -> old != null && new != null && old.complete && old.sameCharger(new)
        else -> false
    }
}

// Display copies only. Never pass a combined row to the DAO or health estimator.
// Do not count the short unplugged interval as time on the charger (or vice versa).
private fun join(a: Session, b: Session): Session {
    val parts = listOf(a,b)
    val span = parts.sumOf { it.span }
    val total = if (parts.all { it.net != null }) parts.sumOf { it.net!! } else null
    val spans = parts.flatMap { it.spans }
    return parts.maxBy { it.span }.copy(start=a.start, last=b.last, initial=a.initial, level=b.level,
        closed=b.closed, span=span, screenTime=parts.sumOf { it.screenTime },
        peakW=parts.mapNotNull { it.peakW }.maxOrNull(), maxTemp=parts.mapNotNull { it.maxTemp }.maxOrNull(),
        counterOk=false, netIntegral=total ?: 0.0, covered=if (total != null) span else 0,
        estimatedCapacity=null,
        signals=if (parts.all { it.signals == null }) null else SignalSpans.encode(spans)
    ).also { it.detecting = b.signals != null && b.spans.isEmpty() }
}

private inline fun collapse(rows: List<Session>, same: (Session,Session,Session) -> Boolean): List<Session> {
    val result = mutableListOf<Session>()
    for (row in rows) {
        val gap = result.lastOrNull()
        val before = result.getOrNull(result.lastIndex-1)
        if (gap != null && before != null && same(before,gap,row)) {
            result.removeAt(result.lastIndex)
            result[result.lastIndex] = join(before,row)
        } else result.add(row)
    }
    return result
}

// Input and output are newest-first. Charges are joined first, so a charger that was
// tried for a few seconds is not swallowed by the idle time around it.
fun mergeRecords(newest: List<Session>): List<Session> {
    val charges = collapse(newest.asReversed()) { a,gap,b -> a.kind != 0 && sameCharge(a,gap,b) }
    return collapse(charges) { a,blip,b -> a.kind == 0 && (pause(a,blip,b) ?: Long.MAX_VALUE) <= LONG_GAP }.asReversed()
}

@Composable
fun displayRecords(app: VoltApp, active: Session?): List<Session> {
    val closed by remember(app) { app.dao.sessions(false,Int.MAX_VALUE) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    return remember(closed,active) {
        if (active == null || active.closed) mergeRecords(closed)
        else mergeRecords(listOf(active) + closed.filterNot { it.start == active.start })
    }
}
