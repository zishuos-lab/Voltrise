package dev.voltlog.s25

// The newest candidate can be an outlier. Never include it in the mean until the
// user corrects the design capacity and it passes the same filter as older data.
data class CapacityStats(val design: DesignCapacity, private val candidates: List<Double> = emptyList(), val reference: Int? = null) {
    private val valid = candidates.filter { it in design.range }.take(10)
    val count = valid.size
    val average = valid.takeIf { it.isNotEmpty() }?.average()
    val check = reference?.let { design.suspicious(it.toDouble()) } == true ||
        candidates.firstOrNull()?.let(design::suspicious) == true
    val prompt = when {
        check -> tr(R.string.capacity_check)
        design.mah == null -> tr(R.string.capacity_needed)
        else -> null
    }

    fun health(soh: Int?): String? {
        if (soh != null) return "$soh%"
        val mah = design.mah ?: return null
        if (check || average == null) return null
        return (average * 100 / mah).f() + "%"
    }

    fun fullMah(soh: Int?): Double? {
        if (check) return null
        val mah = design.mah ?: return average ?: reference?.toDouble()
        return soh?.let { mah * it / 100.0 } ?: average ?: mah.toDouble()
    }
}
