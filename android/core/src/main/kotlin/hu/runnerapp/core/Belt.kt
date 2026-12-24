package hu.runnerapp.core

/** Futópad: a szalag sebességének állításai időrendben; kmh = 0 a szünet. Beltérben nincs GPS, a távot ebből becsüljük. */
data class BeltStep(val atMs: Long, val kmh: Double)

object Belt {
    fun parse(s: String): List<BeltStep> = s.split(';').mapNotNull { x -> x.split(':').takeIf { it.size == 2 }?.let { (a, b) -> BeltStep(a.toLongOrNull() ?: return@mapNotNull null, b.toDoubleOrNull() ?: return@mapNotNull null) } }
    fun format(x: List<BeltStep>) = x.joinToString(";") { "${it.atMs}:${it.kmh}" }

    /** (futott idő mp-ben, megtett táv méterben) a megadott pillanatig. */
    fun sum(x: List<BeltStep>, nowMs: Long): Pair<Double, Double> {
        var t = 0.0
        var d = 0.0
        for ((i, s) in x.withIndex()) {
            val dt = maxOf(0L, (x.getOrNull(i + 1)?.atMs ?: nowMs) - s.atMs) / 1000.0
            if (s.kmh > 0) { t += dt; d += dt * s.kmh / 3.6 }
        }
        return t to d
    }

    fun distance(kmh: Double, seconds: Double) = rnd(kmh / 3.6 * seconds, 1)
}
