package hu.runnerapp.core

import kotlin.math.abs
import kotlin.math.max
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class FoodData(
    val id: String = "", val name: String, val category: String = "", @SerialName("kcal_100g") val kcal: Double? = null, @SerialName("protein_100g") val protein: Double? = null,
    @SerialName("carbs_100g") val carbs: Double? = null, @SerialName("fat_100g") val fat: Double? = null, @SerialName("fiber_100g") val fiber: Double? = null,
    @SerialName("salt_100g") val salt: Double? = null, val portionLabel: String? = null, val favorite: Int? = 0, val allowed: Int? = 1,
)

@Serializable data class FoodAmount(val food: FoodData, val grams: Double)
@Serializable data class Macros(val kcal: Double = 0.0, val protein: Double = 0.0, val carbs: Double = 0.0, val fat: Double = 0.0, val fiber: Double = 0.0, val salt: Double = 0.0)

@Serializable
data class Per100(
    @SerialName("kcal_100g") val kcal: Double, @SerialName("protein_100g") val protein: Double, @SerialName("carbs_100g") val carbs: Double,
    @SerialName("fat_100g") val fat: Double, @SerialName("fiber_100g") val fiber: Double, @SerialName("salt_100g") val salt: Double, val totalG: Double,
)

@Serializable data class MenuItem(val slot: String, val foodId: String, val name: String, val grams: Double)
@Serializable data class FixedItem(val slot: String, val foodId: String)
@Serializable data class DayMenu(val items: List<MenuItem>, val totals: Macros)
@Serializable data class ShoppingItem(val category: String, val name: String, val grams: Double)

object Nutrition {
    private fun raw(items: List<FoodAmount>): DoubleArray {
        val s = DoubleArray(6)
        for ((f, g) in items) listOf(f.kcal, f.protein, f.carbs, f.fat, f.fiber, f.salt).forEachIndexed { i, v -> s[i] += (v ?: 0.0) * g / 100 }
        return s
    }

    fun total(items: List<FoodAmount>): Macros = raw(items).map { rnd(it, 1) }.let { Macros(it[0], it[1], it[2], it[3], it[4], it[5]) }

    /** Recept mint étel: 100 g-ra vetített értékek (nyers összsúlyra). */
    fun recipePer100(items: List<FoodAmount>): Per100 {
        val g = items.sumOf { it.grams }
        if (g <= 0) return Per100(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        val t = raw(items).map { rnd(it / g * 100, 2) }
        return Per100(t[0], t[1], t[2], t[3], t[4], t[5], rnd(g, 1))
    }

    /** Milyen szerepet tölthet be az étel a generált menüben. */
    fun role(f: FoodData): String? {
        val c = f.category
        val p = f.portionLabel.orEmpty()
        val kcal = f.kcal ?: 0.0
        val prot = f.protein ?: 0.0
        val fat = f.fat ?: 0.0
        return when {
            c in setOf("hús", "hal") && prot >= 15 && fat <= 12 -> "main"
            c == "tejtermék" && prot >= 9 && fat <= 6 -> "dairy"
            f.name == "Tojás, egész" -> "egg"
            f.name == "Burgonya, nyers" || f.name == "Édesburgonya, nyers" || (c == "gabona" && "szárazon" in p) -> "garnish"
            c == "gabona" && fat <= 8 && ("szelet" in p || "darab" in p || "lap" in p || f.name == "Zabpehely") -> "bread"
            c == "zöldség" && kcal <= 45 && prot < 5 -> "veg"
            c == "olajos mag" -> "nut"
            c == "gyümölcs" && kcal <= 100 -> "fruit"
            f.name in setOf("Olívaolaj", "Napraforgóolaj", "Repceolaj") -> "oil"
            else -> null
        }
    }

    private class Part(val roles: String, val grams: Double, val scale: Char?)
    private class Pick(val slot: String, val food: FoodData, val grams: Double, val scale: Char?)

    private val MEALS = linkedMapOf(
        "breakfast" to listOf(Part("egg|dairy", 165.0, 'p'), Part("bread", 60.0, 'c'), Part("veg", 100.0, null)),
        "snack1" to listOf(Part("dairy", 200.0, 'p'), Part("fruit", 120.0, null), Part("nut", 20.0, null)),
        "lunch" to listOf(Part("main", 180.0, 'p'), Part("garnish", 80.0, 'c'), Part("veg", 150.0, null), Part("oil", 10.0, null)),
        "snack2" to listOf(Part("dairy", 150.0, 'p'), Part("fruit", 120.0, null), Part("bread", 40.0, 'c')),
        "dinner" to listOf(Part("main", 150.0, 'p'), Part("garnish", 70.0, 'c'), Part("veg", 150.0, null), Part("oil", 10.0, null)),
    )

    /** Napi menü az engedélyezett ételekből ±5% kalória- és fehérjepontossággal. Kedvencek előnyben; fixed: megtartott ételek. */
    fun generateDay(foods: List<FoodData>, kcal: Double, protein: Double, seed: Long, fixed: List<FixedItem> = emptyList()): DayMenu? {
        val pools = foods.filter { (it.allowed ?: 1) != 0 }.sortedBy { it.id }.groupBy { role(it) }
            .mapValues { (_, fs) -> fs.filter { (it.favorite ?: 0) != 0 }.ifEmpty { fs } }
        val byId = foods.associateBy { it.id }
        val mod = 2147483648L
        var x = (seed * 7919 + 17).mod(mod)
        fun next(n: Int): Int { x = (x * 1103515245L + 12345L).mod(mod); return if (n == 0) 0 else ((x / 65536) % n).toInt() }
        var best: Pair<Double, List<Pair<Pick, Double>>>? = null
        for (round in 0 until 300) {
            val picks = mutableListOf<Pick>()
            val used = mutableSetOf<String>()
            for ((slot, parts) in MEALS) {
                val kept = fixed.filter { it.slot == slot }.mapNotNull { byId[it.foodId] }
                for (part in parts) {
                    val roles = part.roles.split("|")
                    val have = roles.filter { it in pools }
                    val r = next(have.size)
                    val all = if (have.isEmpty()) emptyList() else pools.getValue(have[r])
                    val opts = all.filter { it.id !in used }.ifEmpty { all }
                    val k = next(opts.size)
                    val f = kept.firstOrNull { role(it) in roles } ?: opts.getOrNull(k) ?: continue
                    used += f.id
                    val g = if ("urgonya" in f.name) 300.0 else if (f.category == "tojás" && part.grams < 100) 55.0 else part.grams
                    picks += Pick(slot, f, g, part.scale)
                }
            }
            val s = solve(picks, kcal, protein)
            if (s != null && (best == null || s.first < best.first)) best = s
            if (best != null && best.first <= 0.05) break
        }
        if (best == null || best.first > 0.05) return null
        return DayMenu(best.second.map { (p, g) -> MenuItem(p.slot, p.food.id, p.food.name, g) }, total(best.second.map { (p, g) -> FoodAmount(p.food, g) }))
    }

    private fun solve(picks: List<Pick>, kcal: Double, protein: Double): Pair<Double, List<Pair<Pick, Double>>>? {
        val s = mapOf('p' to DoubleArray(2), 'c' to DoubleArray(2), null to DoubleArray(2))
        for (p in picks) {
            val m = raw(listOf(FoodAmount(p.food, p.grams)))
            s.getValue(p.scale)[0] += m[0]
            s.getValue(p.scale)[1] += m[1]
        }
        val a = s.getValue('p')[0]
        val b = s.getValue('c')[0]
        val c = s.getValue('p')[1]
        val d = s.getValue('c')[1]
        val det = a * d - b * c
        if (abs(det) < 1e-6) return null
        val e = kcal - s.getValue(null)[0]
        val f = protein - s.getValue(null)[1]
        val fp = ((e * d - b * f) / det).coerceIn(0.5, 1.9)
        val fc = ((a * f - e * c) / det).coerceIn(0.4, 2.2)
        val out = picks.map { p ->
            val g = p.grams * when (p.scale) { 'p' -> fp; 'c' -> fc; else -> 1.0 }
            p to if (p.food.name == "Tojás, egész") (max(1, rint(g / 55)) * 55).toDouble() else (max(1, rint(g / 5)) * 5).toDouble()
        }
        val t = total(out.map { (p, g) -> FoodAmount(p.food, g) })
        return max(abs(t.kcal - kcal) / kcal, abs(t.protein - protein) / protein) to out
    }

    fun shopping(items: List<FoodAmount>): List<ShoppingItem> = items.groupBy { it.food.category to it.food.name }
        .map { (k, v) -> ShoppingItem(k.first, k.second, rnd(v.sumOf { it.grams })) }.sortedWith(compareBy({ it.category }, { it.name }))
}
