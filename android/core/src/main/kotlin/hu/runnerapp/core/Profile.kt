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
    fun estMaxHr(age: Int) = 220 - age

    /** Hat határ: Z1 = b0–b1, Z2 = b1–b2, …, Z5 = b4–b5. Karvonen, ha ismert a nyugalmi pulzus. */
    fun hrBounds(maxHr: Int, restingHr: Double? = null): List<Int> {
        val r = restingHr.nz()
        return Conf.items("hr_zones").map { if (r != null) rint(r + it.d("hrr")!! / 100 * (maxHr - r)) else rint(it.d("max")!! / 100 * maxHr) }
    }

    fun zoneOf(hr: Double, b: List<Int>) = if (hr < b[1]) 1 else if (hr < b[2]) 2 else if (hr < b[3]) 3 else if (hr < b[4]) 4 else 5

    /** Egy futástípus pulzussávja: könnyűnél a célzóna teteje, keménynél a célzóna, kicsit lejjebb kezdve. */
    fun hrBand(kind: String, b: List<Int>): List<Int> {
        val c = Conf.runType(kind)
        val lo = c.d("zone_lo")!!.coerceIn(1.0, 5.0).toInt()
        val hi = c.d("zone_hi")!!.coerceIn(1.0, 5.0).toInt()
        return if (c.b("hard")) listOf(b[lo] - 5, b[hi] - if (hi < 5) 5 else 0) else listOf(b[hi - 1], b[hi])
    }

    fun bmr(sex: String, weightKg: Double, heightCm: Double, age: Int) = 10 * weightKg + 6.25 * heightCm - 5 * age + (if (sex == "M") 5 else -161)

    private fun activityFactor(s: Int) = if (s <= 1) 1.3 else if (s <= 3) 1.4 else if (s <= 5) 1.5 else 1.6

    fun targets(p: TargetInput): Targets {
        val base = bmr(p.sex, p.weightKg, p.heightCm, p.age)
        val tdee = base * activityFactor(p.weeklySessions)
        val goal = Conf.goal(p.primaryGoal)
        var adj = goal.d("kcal_pct")!! / 100
        val bmi = p.weightKg / (p.heightCm / 100).pow(2)
        if (adj < 0 && (bmi < 20 || p.age < 18)) adj = 0.0
        val avg = tdee * (1 + adj)
        val trainDays = p.weeklySessions.coerceIn(0, 7)
        val bonus = Conf.v("train_bonus_kcal")
        val floor = max(base, if (p.sex == "M") 1500.0 else 1200.0)
        fun r50(x: Double) = rint(max(x, floor) / 50) * 50
        val train = r50(avg + bonus * (7 - trainDays) / 7)
        val rest = r50(avg - bonus * trainDays / 7)
        val protein = rint(p.weightKg * goal.d("protein")!! / 5) * 5
        val fat = rint(p.weightKg * Conf.v("fat_g_kg") / 5) * 5
        val mid = (train + rest) / 2.0
        val carbs = max(0, rint((mid - 4 * protein - 9 * fat) / 4 / 5) * 5)
        return Targets(rint(base), rint(tdee), train, rest, protein, fat, carbs)
    }

    fun riegel(t: Double, d1: Double, d2: Double) = t * (d2 / d1).pow(1.06)

    /** 5 km-es idő becslése egy futásból; könnyű futásnál a pulzustartalékkal felskálázva. */
    fun est5k(distanceM: Double, durationS: Double, avgHr: Double?, maxHr: Int, restingHr: Double? = null): Double {
        val hr = avgHr.nz()
        if (hr != null && hr < 0.9 * maxHr) {
            val rest = restingHr.nz() ?: Conf.v("default_rest_hr")
            // a tempó lassabban nő, mint a pulzus: így egy valóban könnyű futás tempója a könnyű sávba esik
            val scale = min(1.3, max(1.0, (0.93 * maxHr - rest) / max(1.0, hr - rest)).pow(0.6))
            return 5000 / (distanceM / durationS * scale)
        }
        return riegel(durationS, distanceM, 5000.0)
    }

    /** Tempótartományok mp/km-ben (gyors, lassú) az 5 km-es tempóból. */
    fun paceZones(t5k: Double): Map<String, List<Int>> {
        val p = t5k / 5
        return Conf.items("pace_zones").associate { it.s("code")!! to listOf(rint(p * it.d("fast")!!), rint(p * it.d("slow")!!)) }
    }
}
