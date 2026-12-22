package hu.runnerapp.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlinx.serialization.Serializable

@Serializable
data class TargetInput(val sex: String, val age: Int, val weightKg: Double, val heightCm: Double, val weeklySessions: Int, val primaryGoal: String)

@Serializable
data class Targets(val bmr: Int, val tdee: Int, val kcalTrain: Int, val kcalRest: Int, val proteinG: Int, val fatG: Int, val carbsG: Int)

object Profile {
    private val PCT_HRR = listOf(0.5, 0.6, 0.7, 0.8, 0.9, 1.0)
    private val PCT_MAX = listOf(0.53, 0.63, 0.73, 0.82, 0.91, 1.0)
    private val KCAL_ADJ = mapOf("fat_loss" to -0.20, "muscle" to 0.10, "strength" to 0.05)
    private val PROTEIN = mapOf("fat_loss" to 1.95, "muscle" to 1.9, "strength" to 1.8)

    fun estMaxHr(age: Int) = 220 - age

    /** Hat határ: Z1 = b0–b1, Z2 = b1–b2, …, Z5 = b4–b5. Karvonen, ha ismert a nyugalmi pulzus. */
    fun hrBounds(maxHr: Int, restingHr: Double? = null): List<Int> {
        val r = restingHr.nz()
        return if (r != null) PCT_HRR.map { rint(r + it * (maxHr - r)) } else PCT_MAX.map { rint(it * maxHr) }
    }

    fun zoneOf(hr: Double, b: List<Int>) = if (hr < b[1]) 1 else if (hr < b[2]) 2 else if (hr < b[3]) 3 else if (hr < b[4]) 4 else 5

    fun bmr(sex: String, weightKg: Double, heightCm: Double, age: Int) = 10 * weightKg + 6.25 * heightCm - 5 * age + (if (sex == "M") 5 else -161)

    private fun activityFactor(s: Int) = if (s <= 1) 1.3 else if (s <= 3) 1.4 else if (s <= 5) 1.5 else 1.6

    fun targets(p: TargetInput): Targets {
        val base = bmr(p.sex, p.weightKg, p.heightCm, p.age)
        val tdee = base * activityFactor(p.weeklySessions)
        var adj = KCAL_ADJ[p.primaryGoal] ?: 0.0
        val bmi = p.weightKg / (p.heightCm / 100).pow(2)
        if (adj < 0 && (bmi < 20 || p.age < 18)) adj = 0.0
        val avg = tdee * (1 + adj)
        val trainDays = p.weeklySessions.coerceIn(0, 7)
        val floor = max(base, if (p.sex == "M") 1500.0 else 1200.0)
        fun r50(x: Double) = rint(max(x, floor) / 50) * 50
        val train = r50(avg + 200.0 * (7 - trainDays) / 7)
        val rest = r50(avg - 200.0 * trainDays / 7)
        val protein = rint(p.weightKg * (PROTEIN[p.primaryGoal] ?: 1.7) / 5) * 5
        val fat = rint(p.weightKg * 0.8 / 5) * 5
        val mid = (train + rest) / 2.0
        val carbs = max(0, rint((mid - 4 * protein - 9 * fat) / 4 / 5) * 5)
        return Targets(rint(base), rint(tdee), train, rest, protein, fat, carbs)
    }

    fun riegel(t: Double, d1: Double, d2: Double) = t * (d2 / d1).pow(1.06)

    /** 5 km-es idő becslése egy futásból; könnyű futásnál a pulzustartalékkal felskálázva. */
    fun est5k(distanceM: Double, durationS: Double, avgHr: Double?, maxHr: Int, restingHr: Double? = null): Double {
        val hr = avgHr.nz()
        if (hr != null && hr < 0.9 * maxHr) {
            val rest = restingHr.nz() ?: 60.0
            val scale = min(1.35, max(1.0, (0.93 * maxHr - rest) / max(1.0, hr - rest)))
            return 5000 / (distanceM / durationS * scale)
        }
        return riegel(durationS, distanceM, 5000.0)
    }

    /** Tempótartományok mp/km-ben (gyors, lassú) az 5 km-es tempóból. */
    fun paceZones(t5k: Double): Map<String, List<Int>> {
        val p = t5k / 5
        return mapOf("recovery" to (1.40 to 1.55), "easy" to (1.25 to 1.40), "long" to (1.28 to 1.42), "tempo" to (1.06 to 1.12), "interval" to (0.96 to 1.01), "rep" to (0.90 to 0.95))
            .mapValues { (_, f) -> listOf(rint(p * f.first), rint(p * f.second)) }
    }
}
