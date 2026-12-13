// Port of Shared/Utility/UnitFormatter.swift

package app.kwi.util

import java.math.MathContext
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

enum class UnitType { metric, imperial }

object UnitFormatter {
    val usesMetricSystem: Boolean
        get() = Locale.getDefault().country !in setOf("US", "LR", "MM")

    private fun fmt3(v: Double): String {
        if (v == 0.0) return "0"
        val bd = java.math.BigDecimal(v).round(MathContext(3, RoundingMode.HALF_EVEN))
        val nf = NumberFormat.getNumberInstance()
        nf.maximumFractionDigits = maxOf(0, bd.scale())
        nf.minimumFractionDigits = maxOf(0, bd.scale())
        return nf.format(bd.toDouble())
    }

    /** format a distance to look nice */
    fun stringFor(meters: Double, unitType: UnitType = if (usesMetricSystem) UnitType.metric else UnitType.imperial): String {
        return when (unitType) {
            UnitType.metric -> when {
                meters >= 1000 -> "${fmt3(meters / 1000)} km"
                meters < 1.0 -> "${fmt3(meters * 100)} cm"
                else -> "${fmt3(meters)} m"
            }
            UnitType.imperial -> {
                val feet = meters / 0.3048
                when {
                    feet >= 5280 -> "${fmt3(feet / 5280)} mi"
                    feet < 1.0 -> "${fmt3(feet * 12)} in"
                    else -> "${fmt3(feet)} ft"
                }
            }
        }
    }
}
