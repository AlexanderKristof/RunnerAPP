package hu.runnerapp.core

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.text.Normalizer
import java.time.LocalDate
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlinx.serialization.Serializable
import org.w3c.dom.Element
import org.w3c.dom.Node

@Serializable data class SheetData(val name: String, val rows: List<List<String>>)
@Serializable data class PlanMeal(val code: String, val slot: String? = null, val name: String, val kcal: Double, val protein: Double)
@Serializable data class PlanExercise(val name: String, val sets: Int, val repMin: Int, val repMax: Int, val timed: Boolean, val note: String)
@Serializable data class PlanWorkout(val code: String, val items: List<PlanExercise>)
@Serializable data class FileRun(val kind: String, val km: Double? = null, val pace: List<Int>? = null, val hrMin: Int? = null, val hrMax: Int? = null, val strides: Int = 0)
@Serializable data class EatMark(val slot: String, val code: String)
@Serializable
data class FileDay(val date: String, val type: String? = null, val title: String, val text: String, val run: FileRun? = null, val workout: String? = null, val maxSets: Int? = null, val meals: List<EatMark>, val done: Boolean,
                   val steps: Int? = null, val weight: Double? = null, val bloat: Int? = null, val note: String)
@Serializable data class PlanFileData(val days: List<FileDay>, val meals: List<PlanMeal>, val workouts: List<PlanWorkout>, val problems: List<String>)
@Serializable data class ExerciseName(val id: String, val name: String, val nameEn: String? = null)

/** Excel-terv olvasása: a munkafüzet cellái, majd a felismert napok, étkezések és edzések. Nem ment semmit. */
object PlanFile {
    private const val LIMIT = 30_000_000
    private val SLOTS = mapOf("reggeli" to "breakfast", "tizorai" to "snack1", "ebed" to "lunch", "uzsonna" to "snack2", "vacsora" to "dinner", "extra" to "extra")
    private val SAME = mapOf("mellhez huzas" to "lehuzas csigan")

    /** xlsx → lapok. A képletek mentett eredményét adja; a dátum a táblázat napszáma marad. */
    fun read(input: InputStream): List<SheetData> {
        val files = HashMap<String, ByteArray>()
        try {
            var total = 0
            ZipInputStream(input).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (!e.name.endsWith(".xml") && !e.name.endsWith(".rels")) continue
                    val out = ByteArrayOutputStream(); val buf = ByteArray(65536)
                    while (true) { val n = z.read(buf); if (n < 0) break; total += n; require(total <= LIMIT) { "ez a táblázat túl nagy" }; out.write(buf, 0, n) }
                    files[e.name] = out.toByteArray()
                }
            }
            fun xml(name: String): Element {
                val b = files.getValue(name)
                require("<!DOCTYPE" !in String(b, 0, minOf(2000, b.size), Charsets.ISO_8859_1)) { "hibás táblázat" }
                return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(b.inputStream()).documentElement
            }
            fun tag(n: Node) = n.nodeName.substringAfter(':')
            fun find(e: Element, name: String): List<Element> = buildList { val l = e.getElementsByTagName("*"); for (i in 0 until l.length) (l.item(i) as Element).let { if (tag(it) == name) add(it) } }
            fun text(e: Element) = find(e, "t").joinToString("") { it.textContent }
            val shared = files["xl/sharedStrings.xml"]?.let { find(xml("xl/sharedStrings.xml"), "si").map(::text) }.orEmpty()
            val rel = find(xml("xl/_rels/workbook.xml.rels"), "Relationship").associate { it.getAttribute("Id") to it.getAttribute("Target").trimStart('/') }
            return find(xml("xl/workbook.xml"), "sheet").map { s ->
                val at = s.attributes
                val id = (0 until at.length).map { at.item(it) }.first { it.nodeName != "id" && tag(it) == "id" }.nodeValue
                val p = rel.getValue(id)
                SheetData(s.getAttribute("name"), find(xml(if (p.startsWith("xl/")) p else "xl/$p"), "row").take(2000).map { r ->
                    val row = ArrayList<String>()
                    for (c in find(r, "c")) {
                        val n = c.getAttribute("r").takeWhile { it in 'A'..'Z' }.fold(0) { a, ch -> a * 26 + (ch - 'A') + 1 }.let { if (it == 0) row.size + 1 else it }
                        if (n > 200) continue
                        val kids = c.childNodes
                        val v = (0 until kids.length).map { kids.item(it) }.firstOrNull { it is Element && tag(it) == "v" }?.textContent.orEmpty()
                        while (row.size < n) row.add("")
                        row[n - 1] = (when { c.getAttribute("t") == "s" && v.isNotEmpty() -> shared[v.toInt()]; c.getAttribute("t") == "inlineStr" -> text(c); else -> v }).trim()
                    }
                    row
                })
            }
        } catch (e: IllegalArgumentException) {
            if (e is NumberFormatException) throw IllegalArgumentException(BAD) else throw e
        } catch (_: Exception) { // sérült zip, hibás XML, hiányzó lap
            throw IllegalArgumentException(BAD)
        }
    }

    private const val BAD = "ez nem olvasható Excel-fájl (.xlsx kell)"

    private val ACCENT = Regex("\\p{M}+")
    fun fold(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(ACCENT, "").replace('×', 'x').replace(Regex("[–—−]"), "-").replace(Regex("\\s+"), " ")
        .replace(Regex("(?<=[0-9]),(?=[0-9])"), ".").trim()

    private fun number(s: String): Double? = fold(s).replace(" ", "").takeIf { Regex("-?[0-9]+(\\.[0-9]+)?([eE]-?[0-9]+)?").matches(it) }?.toDouble()

    private fun date(s: String): String? {
        val n = number(s)
        if (n != null && n >= 40000 && n < 80000) return LocalDate.of(1899, 12, 30).plusDays(n.toLong()).toString()
        val m = Regex("^([0-9]{4})[-./] ?([0-9]{1,2})[-./] ?([0-9]{1,2})").find(s) ?: return null
        val (y, mo, d) = m.destructured
        return runCatching { LocalDate.of(y.toInt(), mo.toInt(), d.toInt()).toString() }.getOrNull()
    }

    /** Az első lap és sor, amelynek a fejlécében minden keresett szó megvan. */
    private fun table(sheets: List<SheetData>, vararg need: String): Pair<List<String>, List<List<String>>>? {
        for (s in sheets) s.rows.take(30).forEachIndexed { i, r ->
            val h = r.map(::fold)
            if (need.all { w -> h.any { it.startsWith(w) } }) return h to s.rows.drop(i + 1)
        }
        return null
    }

    private fun List<String>.col(vararg names: String, but: String? = null) = indexOfFirst { x -> names.any { it in x } && (but == null || but !in x) }
    private fun List<String>.at(i: Int) = getOrElse(i) { "" }

    private class Training(val type: String?, val run: FileRun? = null, val code: String? = null, val sets: Int? = null)

    /** Melyik edzésre utal a szöveg: „A edzés”, „edzés: A”, az edzéslap kódja, vagy ha csak egy edzés van, akkor az. */
    private fun code(texts: List<String>, codes: List<String>): String? {
        for (s in texts) (Regex("(?<![A-Za-zÀ-ž0-9])([A-Z])[ -]edzés").find(s) ?: Regex("[Ee]dzés:? ?[(]?([A-Z])(?![A-Za-zÀ-ž0-9])").find(s))?.let { return it.groupValues[1] }
        fun plain(s: String) = " " + fold(s).replace(Regex("[^a-z0-9]+"), " ").trim() + " "
        for (s in texts) codes.firstOrNull { it.length > 1 && plain(it) in plain(s) }?.let { return it }
        return codes.singleOrNull()
    }

    /** A szövegben megadott tempósáv mp/km-ben, pl. „6:30–6:50/km”. */
    fun paceIn(text: String): List<Int>? = Regex("([0-9]{1,2}):([0-9]{2}) ?- ?([0-9]{1,2}):([0-9]{2})").find(fold(text))?.groupValues?.drop(1)?.map { it.toInt() }?.let { listOf(it[0] * 60 + it[1], it[2] * 60 + it[3]).sorted() }

    /** A leggyakoribb tempósáv; egyenlőségnél a korábbi. */
    fun usual(paces: List<List<Int>>): List<Int>? = paces.maxByOrNull { p -> paces.count { it == p } }

    /** Egy nap edzése a szövegéből. Futás mellett is lehet edzés; "" = van, de nem derül ki, melyik. */
    private fun training(title: String, detail: String, codes: List<String>): Training {
        val t = fold(title); val d = fold(detail); val most = Regex("([0-9]+) ?sorozat").find(d)?.groupValues?.get(1)?.toInt()
        if ("futas" in t) {
            val kind = when { "szakasz" in t || "interv" in t -> "INTERVAL"; "tempo" in t -> "TEMPO"; "hosszu" in t -> "LONG"; "regener" in t -> "RECOVERY"; else -> "EASY" }
            val too = "nincs edzes" !in d && Regex("edzes(?! utan| elott)|sulyzo").containsMatchIn("$t. $d")
            val code = if (too && codes.isNotEmpty()) code(listOf(title, detail), codes).orEmpty() else null
            val h = Regex("pulzus[^0-9]{0,12}([0-9]{2,3})(?: ?- ?([0-9]{2,3}))?(?![0-9]| alatt)").find(d)?.groupValues
            return Training("RUN", FileRun(kind, Regex("([0-9]+(?:\\.[0-9]+)?) ?km").find(t)?.groupValues?.get(1)?.toDouble(), paceIn(detail),
                h?.takeIf { it[2].isNotEmpty() }?.get(1)?.toInt(), h?.let { it[2].ifEmpty { it[1] }.toInt() }, Regex("([0-9]+) ?x ?[0-9]+ ?mp[^.;]*gyorsit").find(d)?.groupValues?.get(1)?.toInt() ?: 0), code, most.takeIf { !code.isNullOrEmpty() })
        }
        if ("edzes" in t || "sulyzo" in t || "erosit" in t)
            return Training("WORKOUT", null, Regex("^([a-z]) edzes").find(t)?.groupValues?.get(1)?.uppercase() ?: code(listOf(title, detail), codes), most)
        return Training(if (t.isEmpty() || "piheno" in t || "seta" in t) "REST" else null)
    }

    /** A program által ismert forma: Dátum + Edzés + étkezésoszlopok; Kód + kcal; Edzés + Gyakorlat + Sorozat. */
    fun parse(sheets: List<SheetData>): PlanFileData {
        val problems = ArrayList<String>(); val days = ArrayList<FileDay>(); val meals = ArrayList<PlanMeal>()
        table(sheets, "kod", "kcal")?.let { (h, rows) ->
            val code = h.col("kod"); val typ = h.col("tipus", "etkezes"); val what = h.col("mit", "nev", "etel", "leiras"); val kcal = h.col("kcal"); val prot = h.col("feherje")
            for (r in rows) {
                val k = number(r.at(kcal)) ?: continue
                if (r.at(code).isNotEmpty() && k > 0) meals += PlanMeal(r.at(code), SLOTS[fold(r.at(typ))], r.at(what).ifEmpty { r.at(code) }, k, number(r.at(prot)) ?: 0.0)
            }
        }
        val known = meals.associate { it.code.lowercase() to it.code }
        val by = LinkedHashMap<String, MutableList<PlanExercise>>()
        table(sheets, "edzes", "gyakorlat", "sorozat")?.let { (h, rows) ->
            val code = h.col("edzes"); val ex = h.col("gyakorlat"); val sets = h.col("sorozat"); val note = h.col("megjegyzes")
            var cur = ""
            for (r in rows) {
                cur = r.at(code).ifEmpty { cur }
                val m = Regex("^([0-9]+) ?x ?([0-9]+)(?: ?- ?([0-9]+))?( ?mp)?").find(fold(r.at(sets)))?.groupValues
                if (r.at(ex).isEmpty() || cur.isEmpty() || m == null) continue
                val extra = r.at(sets).replace(Regex("^[0-9]+ ?[x×X] ?[0-9]+(?: ?[-–] ?[0-9]+)? ?(?:mp)? ?"), "").trim()
                by.getOrPut(cur.uppercase().replace(" EDZÉS", "")) { ArrayList() } += PlanExercise(r.at(ex), m[1].toInt(), m[2].toInt(), m[3].ifEmpty { m[2] }.toInt(), m[4].isNotEmpty(), listOf(extra, r.at(note)).filter { it.isNotEmpty() }.joinToString(". "))
            }
        }
        val workouts = by.map { (k, v) -> PlanWorkout(k, v) }
        val (h, rows) = table(sheets, "datum", "edzes") ?: return PlanFileData(emptyList(), meals, workouts, listOf("Nem találtam olyan lapot, amelyen van „Dátum” és „Edzés” oszlop."))
        val date = h.col("datum"); val train = h.col("edzes", but = "kesz"); val detail = h.col("reszlet"); val move = h.col("seta", "mozgas")
        val done = h.col("kesz"); val steps = h.col("lepes"); val weight = h.col("suly", but = "sulyzo"); val bloat = h.col("puffad"); val note = h.col("megjegyzes")
        val slots = h.withIndex().mapNotNull { (i, x) -> SLOTS[x]?.let { i to it } }
        for (r in rows) {
            val d = date(r.at(date)) ?: continue
            if (days.any { it.date == d }) continue
            val t = training(r.at(train), r.at(detail), workouts.map { it.code })
            if (t.code == "") problems += "$d: nem derült ki, melyik edzés tartozik a futás mellé."
            if (t.type == null) problems += "$d: nem ismertem fel az edzést: ${r.at(train)}"
            val eat = ArrayList<EatMark>()
            for ((i, slot) in slots) {
                val cell = r.at(i)
                for (c in if (cell.lowercase() in known) listOf(cell) else cell.split(Regex("[,;]| \\+ ")).map { it.trim() }.filter { it.isNotEmpty() })
                    known[c.lowercase()]?.let { eat += EatMark(slot, it) } ?: run { problems += "$d: ismeretlen étkezéskód: $c" }
            }
            days += FileDay(d, t.type, r.at(train), listOf(r.at(detail), r.at(move)).filter { it.isNotEmpty() }.joinToString(". "), t.run, t.code?.ifEmpty { null }, t.sets, eat, fold(r.at(done)) in setOf("x", "igen", "kesz", "1", "true"),
                number(r.at(steps))?.takeIf { it >= 0 && it < 200000 }?.toInt(), number(r.at(weight))?.takeIf { it in 30.0..300.0 }, Regex("^[1-5]").find(fold(r.at(bloat)))?.value?.toInt(), r.at(note))
        }
        if (days.isEmpty()) problems += "Nem találtam dátummal kitöltött napot."
        // ahol nincs tempó, ott a terv többi hasonló futásáé érvényes, nem a program becslése
        val full = days.map { x -> if (x.run == null || x.run.pace != null || x.run.kind == "INTERVAL") x else x.copy(run = x.run.copy(pace = usual(days.filter { it.run?.kind == x.run.kind && paceIn(it.text) != null }.mapNotNull { it.run?.pace }))) }
        return PlanFileData(full, meals, workouts, problems)
    }

    /** Átvehető nap: a mai és a későbbi, a múltból csak az, amit elvégzettnek jelöltek. */
    fun usable(d: FileDay, today: String) = d.type != null && (d.date >= today || d.done)

    /** Beolvasás előtti összegzés soronként. */
    fun summary(p: PlanFileData, today: String): List<String> = buildList {
        val use = p.days.filter { usable(it, today) }
        fun n(k: String) = use.count { it.type == k }
        val both = use.count { it.type == "RUN" && it.workout != null }
        if (use.isNotEmpty()) add("${use.size} nap terve ${Life.huDate(use[0].date)} – ${Life.huDate(use.maxOf { it.date })} között: ${n("RUN")} futás${if (both > 0) " (ebből $both edzéssel együtt)" else ""}, ${n("WORKOUT")} edzés, ${n("REST")} pihenőnap.")
        (p.days.count { it.type != null } - use.size).takeIf { it > 0 }?.let { add("$it elmúlt nap kimarad, mert nincs késznek jelölve.") }
        p.days.count { it.date >= today && it.meals.isNotEmpty() }.takeIf { it > 0 }?.let { add("$it nap étrendje, ${p.meals.size} ételkóddal.") }
        if (p.workouts.isNotEmpty()) add("Edzések: " + p.workouts.joinToString(", ") { "${it.code} (${it.items.size} gyakorlat)" } + ".")
        p.days.count { it.steps != null || it.weight != null || it.bloat != null }.takeIf { it > 0 }?.let { add("$it nap kitöltött adatai (lépés, súly, közérzet).") }
        addAll(p.problems)
    }

    /** A legjobban illő gyakorlat azonosítója; „vagy” esetén a jobban illő változaté. */
    fun matchExercise(name: String, exercises: List<ExerciseName>): String? {
        class Key(val a: Int, val first: Boolean, val b: Int, val c: Int, val name: String, val id: String)
        val order = compareBy<Key>({ it.a }, { it.first }, { it.b }, { it.c }, { it.name }, { it.id })
        val split = Regex("[^a-z0-9]+")
        val all = exercises.flatMap { e -> listOf(e.name, e.nameEn.orEmpty()).map { n -> Triple(e.id, n, fold(n).split(split).filter { it.isNotEmpty() }) } }
        return fold(name).split(" vagy ").flatMap { part ->
            val words = (SAME[part] ?: part).split(split).filter { it.isNotEmpty() }
            all.mapNotNull { (id, n, have) ->
                val hit = words.count { w -> have.any { x -> w.take(6) == x.take(6) || minOf(w.length, x.length) >= 5 && w.take(5) == x.take(5) } }
                if (words.isNotEmpty() && have.isNotEmpty() && hit * 10 >= words.size * 7) Key(-(hit * 100 / words.size), have[0].take(5) != words[0].take(5), abs(have.size - words.size), n.length, n, id) else null
            }
        }.minWithOrNull(order)?.id
    }

    /** A felismert futás a program saját formájában. */
    fun runPlan(r: FileRun, base: RunPlan, note: String): RunPlan =
        base.copy(note = note, pace = r.pace ?: base.pace, hr = r.hrMax?.let { listOf(r.hrMin ?: minOf(base.hr[0], it - 10), it) } ?: base.hr, strides = if (r.strides > 0) r.strides else base.strides)
}
