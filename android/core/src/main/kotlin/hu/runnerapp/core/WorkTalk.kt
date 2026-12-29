package hu.runnerapp.core

import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable

@Serializable data class TalkExercise(val id: String, val name: String, val nameEn: String? = null, val measure: String? = null)
@Serializable data class WorkIn(val text: String, val exercises: List<TalkExercise>, val mine: List<String> = emptyList())
@Serializable data class WorkSet(val reps: Int? = null, val weightKg: Double? = null, val durationS: Int? = null, val distanceM: Double? = null)
/** id: null, ha a nevet nem ismertük fel. */ @Serializable data class WorkItem(val said: String, val id: String?, val sets: List<WorkSet>)
/** kind: "done" (a tervezett edzés megvan), "sets" (felsorolt gyakorlatok) vagy "". day: 0, -1, -2. */
@Serializable data class Worked(val kind: String = "", val day: Int = 0, val minutes: Int? = null, val items: List<WorkItem> = emptyList())
@Serializable data class PlannedIn(val item: PlanItem, val last: List<WorkSet> = emptyList(), val measure: String)
@Serializable data class NeedItem(val sets: Int, val repMin: Int, val repMax: Int, val restS: Int, val measure: String, val both: Boolean = false)
@Serializable data class NeedIn(val items: List<NeedItem> = emptyList(), /** A korábbi alkalmak percei. */ val past: List<Double> = emptyList(), val km: Double? = null, val pace: List<Int>? = null)
/** train: maga az edzés percben; measured: a korábbi edzéseidből; low, high: öltözéssel, átöltözéssel együtt. */ @Serializable data class TimeNeed(val train: Int, val measured: Boolean, val low: Int, val high: Int)

/** Kimondott edzés értelmezése és az edzés időigénye (a worktalk.py párja). */
object WorkTalk {
    private val NUM: Map<String, Int> = buildMap {
        put("ket", 2); put("harma", 3); put("tiz", 10); put("husz", 20); put("szaz", 100)
        val tens = listOf("tizen" to 10, "huszon" to 20, "harminc" to 30, "negyven" to 40, "otven" to 50, "hatvan" to 60, "hetven" to 70, "nyolcvan" to 80, "kilencven" to 90)
        listOf("egy", "ketto", "harom", "negy", "ot", "hat", "het", "nyolc", "kilenc").forEachIndexed { i, u -> put(u, i + 1); tens.forEach { (t, n) -> put(t + u, n + i + 1); if (n >= 30) put(t, n) } }
        tens.forEach { (t, n) -> put(t + "ket", n + 2) }
    }
    private val UNITS = listOf("x" to "x|szor|szer|sorozat[a-z]*|szeria[a-z]*|kor|kort|korben", "reps" to "ismetles[a-z]*|ism|db|darab[a-z]*", "kg" to "kg|kilo[a-z]*", "s" to "mp|masodperc[a-z]*", "min" to "perc[a-z]*", "h" to "ora[a-z]*", "m" to "m|meter[a-z]*").map { (k, r) -> k to Regex(r) }
    private val FILL = ("a az es is meg majd aztan utana plusz illetve volt voltak ma mai reggel delelott delutan este tegnap tegnapelott csinaltam megcsinaltam nyomtam lenyomtam megvolt megvan kesz letudtam befejeztem vegeztem elvegeztem " +
        "ird irj be naplozd naplo naploba edzes edzest edzeseket edzettem edzesen figyelsz na hat szoval akkor most en ezt azt hogy volt egy osszesen kb korulbelul oldalankent karonkent labankent mindket egyenkent sulyzoval sullyal suly kilos").split(' ').toSet()
    private val DONE = Regex("\\bedzettem\\b|\\bedzes[a-z]*\\b.*\\b(megvan|megvolt|kesz|megcsinaltam|letudtam|lenyomtam|befejeztem|elvegeztem|vegeztem|csinaltam)\\b|\\b(megcsinaltam|megvan|megvolt|kesz|lenyomtam|letudtam|befejeztem|elvegeztem|vegeztem|csinaltam|naplozd|ird be|pipald ki)\\b.*\\bedzes")
    private val NOT = Regex("\\?|\\b(nem|holnap[a-z]*|majd fog[a-z]*|fogok|emlekeztess|emlekezteto[a-z]*|szolj|ebressz|ertesits|naptar[a-z]*|pihenonap[a-z]*|ettem|ittam|futas[a-z]*|futottam)\\b|^(mi|mit|mennyi|mennyit|mikor|hany|hogy|hogyan|milyen|mutasd|miert)\\b")
    private val CALL = Regex("^(?:(?:he|na)[ ,]+)?figyelsz[ ,.?!]+")
    private val WORD = Regex("[0-9]+(?:\\.[0-9]+)?|[a-z]+|[,;.+]")
    private val JOIN = setOf("es", "majd", "aztan", "utana", "plusz", "illetve", "meg")

    private class Num(val v: Double, val u: String)
    private sealed interface G { class N(val x: MutableList<Num>) : G; class W(val x: MutableList<String>) : G; data object Sep : G }

    private fun value(w: String): Double? = (listOf(w) + listOf("ot", "et", "at", "os", "es", "as", "t").filter { w.endsWith(it) }.map { w.dropLast(it.length) }).firstNotNullOfOrNull { NUM[it] }?.toDouble()

    private fun tokens(text: String): List<Pair<String, Any>> {
        val out = ArrayList<Pair<String, Any>>()
        for (w in WORD.findAll(PlanFile.fold(text.replace(Regex("(?<![\\p{L}\\p{N}_])[Hh]át(?![\\p{L}\\p{N}_])"), " "))).map { it.value }) {
            val times = if (w.length > 4 && (w.endsWith("szor") || w.endsWith("szer"))) value(w.dropLast(4)) else null
            val unit = if (out.lastOrNull()?.first == "n") UNITS.firstOrNull { it.second.matches(w) }?.first else null
            when {
                w[0].isDigit() -> out += "n" to w.toDouble()
                !w[0].isLetter() || w in JOIN -> out += "sep" to w
                w == "fel" -> out += "n" to 0.5
                w == "masfel" -> out += "n" to 1.5
                times != null -> { out += "n" to times; out += "u" to "x" }
                unit != null -> out += "u" to unit
                else -> out += value(w)?.let { "n" to it } ?: ("w" to w)
            }
        }
        return out.filterIndexed { i, t -> !(t.first == "n" && t.second == 1.0 && out.getOrNull(i + 1)?.first == "w") } // „egy” névelőként nem szám
    }

    private fun groups(ts: List<Pair<String, Any>>): List<G> {
        val g = ArrayList<G>()
        ts.forEachIndexed { i, (k, v) ->
            val last = g.lastOrNull()
            when {
                k == "n" -> { val n = Num(v as Double, ts.getOrNull(i + 1)?.takeIf { it.first == "u" }?.second as String? ?: ""); if (last is G.N) last.x += n else g += G.N(mutableListOf(n)) }
                k == "sep" -> g += G.Sep
                k == "w" && v !in FILL -> if (last is G.W) last.x += v as String else g += G.W(mutableListOf(v as String))
            }
        }
        return g
    }

    private fun sets(nums: List<Num>, measure: String): List<WorkSet> {
        var count: Int? = null; var reps = ArrayList<Int>(); var kg: Double? = null; var sec: Int? = null; var dist: Double? = null
        for (n in nums) when (n.u) { "x" -> count = n.v.toInt(); "kg" -> kg = n.v; "s" -> sec = n.v.toInt(); "min" -> sec = rint(n.v * 60); "m" -> dist = n.v; "h" -> Unit; else -> reps += n.v.toInt() }
        if (reps.isNotEmpty() && (sec ?: 0) == 0 && measure == "time") { sec = reps.last(); reps = ArrayList() }
        else if (reps.isNotEmpty() && dist == null && measure == "distance") { dist = reps.last().toDouble(); reps = ArrayList() }
        val n = max(1, min(count?.takeIf { it != 0 } ?: max(1, reps.size), 20))
        return List(n) { i -> WorkSet(reps.getOrNull(min(i, reps.size - 1))?.let { min(it, 1000) }, kg?.takeIf { it > 0 && it <= 500 }, sec, dist) }
    }

    private fun find(words: List<String>, all: List<TalkExercise>, mine: Set<String>): String? {
        val s = words.joinToString(" "); val names = listOf(s, words.joinToString("")) + if (s.endsWith("t") && words.last().length > 4) listOf(s.dropLast(1)) else emptyList()
        return listOf(all.filter { it.id in mine }, all).firstNotNullOfOrNull { pool -> val p = pool.map { ExerciseName(it.id, it.name, it.nameEn) }; names.firstNotNullOfOrNull { PlanFile.matchExercise(it, p) } }
    }

    fun parse(i: WorkIn): Worked {
        val low = PlanFile.fold(i.text).replace(CALL, ""); if (NOT.containsMatchIn(low)) return Worked()
        val day = if (Regex("\\btegnapelott\\b").containsMatchIn(low)) -2 else if (Regex("\\btegnap\\b").containsMatchIn(low)) -1 else 0
        val measure = i.exercises.associate { it.id to (it.measure ?: "reps") }; val mine = i.mine.toSet(); val g = groups(tokens(i.text)); val numbersFirst = g.firstOrNull { it != G.Sep } is G.N
        class Item(val said: String, val id: String?, val nums: MutableList<Num>)
        val items = ArrayList<Item>(); var held = mutableListOf<Num>(); var minutes: Int? = null
        g.forEachIndexed { n, x ->
            val next = g.getOrNull(n + 1)
            if (x is G.W) { val id = find(x.x, i.exercises, mine); if (id != null || held.isNotEmpty() || n > 0 && g[n - 1] == G.Sep && next is G.N) { items += Item(x.x.joinToString(" "), id, held); held = mutableListOf() } }
            else if (x is G.N) {
                val v = x.x.toMutableList(); val h = v.firstOrNull { it.u == "h" }
                if (h != null) { minutes = rint(h.v * 60) + v.filter { it.u == "min" }.sumOf { it.v.toInt() }; return@forEachIndexed }
                if (v.size == 1 && v[0].u == "min" && items.isEmpty() && !(next is G.W && find(next.x, i.exercises, emptySet()) != null)) { minutes = v[0].v.toInt(); return@forEachIndexed }
                val after = next is G.W
                if (items.isEmpty()) held = if (after || numbersFirst) v else mutableListOf()
                else if (after && (numbersFirst || n > 0 && g[n - 1] == G.Sep && v.any { it.u == "x" })) {
                    val own = ArrayList<Num>(); val last = items.last()
                    while (v.isNotEmpty() && v[0].u in setOf("kg", "reps") && last.nums.none { it.u == v[0].u }) own += v.removeAt(0)
                    last.nums += own; held = v
                } else items.last().nums += v
            }
        }
        val out = items.filter { it.nums.isNotEmpty() }.map { WorkItem(it.said, it.id, sets(it.nums, measure[it.id] ?: "reps")) }
        if (out.any { it.id != null }) return Worked("sets", day, minutes, out)
        return if (DONE.containsMatchIn(low)) Worked("done", day, minutes) else Worked()
    }

    /** A terv szerinti sorozatok: a legutóbb elért számokkal, elsőre a terv alsó határával. */
    fun planned(i: PlannedIn): List<WorkSet> = List(max(1, i.item.sets)) { n ->
        val s = i.last.getOrNull(min(n, i.last.size - 1)); val low = (if (i.item.repMin != 0) i.item.repMin else i.item.repMax).takeIf { it != 0 }; val m = i.measure
        WorkSet(if (m != "time" && m != "distance") s?.reps?.takeIf { it != 0 } ?: low else null, s?.weightKg, if (m == "time") s?.durationS?.takeIf { it != 0 } ?: low else null, if (m == "distance") s?.distanceM?.takeIf { it != 0.0 } ?: low?.toDouble() else null)
    }

    fun need(i: NeedIn): TimeNeed? {
        val past = i.past.takeLast(7).filter { it in 5.0..240.0 }.sorted(); var train = 0.0; var measured = false
        if (i.items.isNotEmpty()) {
            if (past.size >= 2) { train = past[past.size / 2]; measured = true }
            else for (x in i.items) { val top = (x.repMin + x.repMax) / 2.0; train += x.sets * ((if (x.measure == "time") top else if (x.measure == "distance") 30.0 else top * 3) * (if (x.both) 2 else 1) + x.restS) / 60 }
        }
        if ((i.km ?: 0.0) != 0.0 && !i.pace.isNullOrEmpty()) train += i.km!! * (i.pace[0] + i.pace[1]) / 120.0
        if (train <= 0) return null
        val around = Conf.v("prep_before_min") + Conf.v("prep_after_min"); val spread = Conf.v("prep_spread_min")
        return TimeNeed(rint(train), measured, rint(max(train, train + around - spread)), rint(train + around + spread))
    }
}
