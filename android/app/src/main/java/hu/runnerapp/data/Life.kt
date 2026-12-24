package hu.runnerapp.data

import androidx.room.withTransaction
import hu.runnerapp.core.*
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Hétköznapi segítségek: szünetek, kérdések, cipők, ruhatanács, ételötletek, Excel-terv és a részletes adatok törlése. */

// --- szinkronizált egyedi beállítás (q: válasz egy kérdésre, s: választás) ---
suspend fun Repo.setting(key: String): Any? = dao.overrides().first().firstOrNull { it.key == key }?.let { r -> runCatching { CoreJson.parseToJsonElement(r.value).plain() }.getOrNull() }
suspend fun Repo.setSetting(key: String, value: Any) = save(SettingRow(uid("setting", key), key, toJson(value).toString(), updated_at = dao.overrides().first().firstOrNull { it.key == key }?.updated_at.orEmpty()))

// --- futás adatai: időjárás, hőérzet, cipő ---
suspend fun Repo.editRunInfo(runId: String, f: (RunInfo) -> RunInfo) {
    val id = uid("run_info", runId)
    save(f(dao.runInfo(id).first() ?: RunInfo(id, runId)))
}

/** A legutóbbi futás cipője, ha még használatban van. */
suspend fun Repo.lastShoe(): String? {
    val by = dao.runInfos().first().associateBy { it.run_id }
    val id = dao.runs().first().firstNotNullOfOrNull { by[it.id]?.shoe_id }
    return dao.shoes().first().filter { it.retired == 0 }.let { s -> s.firstOrNull { it.id == id } ?: s.singleOrNull() }?.id
}

class ShoeView(val shoe: Shoe, val stats: ShoeStats, val last: String)

suspend fun Repo.shoes(): List<ShoeView> {
    val by = dao.runInfos().first().associateBy({ it.run_id }, { it.shoe_id }); val runs = dao.runs().first().sortedBy { it.start_time }
    return dao.shoes().first().map { x ->
        val mine = runs.filter { by[it.id] == x.id && Conf.sport(it.run_type).let { k -> k != "bike" && k != "swim" } }.map { ShoeRun(localDate(it.start_time), it.distance_m, it.duration_s, Conf.isWalk(it.run_type)) }
        ShoeView(x, Life.shoe(ShoeInput(x.name, x.start_km, mine)), mine.lastOrNull()?.date.orEmpty())
    }.sortedWith(compareBy<ShoeView> { it.shoe.retired }.thenByDescending { it.last })
}

suspend fun Repo.outfit(now: Weather, plan: String? = null, day: DayWeather? = null): Outfit {
    val by = dao.runInfos().first().associateBy { it.run_id }
    val past = dao.runs().first().filter { Conf.sport(it.run_type) == "run" }.sortedBy { it.start_time }.mapNotNull { r -> by[r.id]?.takeIf { it.temp_c != null }?.let { PastWeather(localDate(r.start_time), it.temp_c, it.feels_c, it.feel) } }
    return Life.outfit(OutfitInput(now, past, today(), null, plan, day))
}

// --- szünetek ---
suspend fun Repo.breaks(): List<BreakSpan> = dao.breaks().first().map { BreakSpan(it.date_from, it.date_to, it.mode) }

suspend fun Repo.addBreak(from: String, to: String, mode: String, reason: String = "") { save(BreakRow(date_from = from, date_to = to, mode = mode, reason = reason)); replan(from, to) }
suspend fun Repo.removeBreak(b: BreakRow) { delete(b); replan(b.date_from, b.date_to) }

/** Az érintett, már elkészült hetek terve újra; a későbbiek úgyis az új időszakkal készülnek. */
private suspend fun Repo.replan(from: String, to: String) {
    val now = monday()
    for (w in listOf(now, addDays(now, 7))) if (from <= addDays(w, 6) && to >= w && (w == now || dao.planDays(w, addDays(w, 6)).first().isNotEmpty())) generateWeek(w)
}

/** A héten kimaradt edzések áttétele a hátralévő napokra. Csak kérésre fut. */
suspend fun Repo.reschedule(): Boolean = planLock.withLock {
    val ws = monday()
    val rows = dao.planDays(ws, addDays(ws, 6)).first()
    if (rows.size != 7 || snapshot().unwell()) return false
    val br = breaks()
    val free = ints(dao.profile().first()?.available_days.orEmpty()).ifEmpty { (1..7).toList() }.filter { Life.dayFactor(addDays(ws, it - 1), br).first != "OFF" }
    val r = Planner.reschedule(rows.map { it.core() }, today(), rows.filter { it.status == "done" }.map { it.date }, free)
    val by = rows.associateBy { it.date }
    for (m in r.moved) save(r.days.first { it.date == m.to }.row(by[m.to], 0).copy(status = "moved"), PlanDay(m.from, "REST").row(by[m.from], 0).copy(status = "missed"))
    r.moved.isNotEmpty()
}

// --- kérdések ---
suspend fun Repo.questions(): List<Question> {
    val s = snapshot()
    if (s.goal == null) return emptyList()
    val moves = (s.runs + s.walks + s.others).map { localDate(it.start_time) } + s.sessions.filter { it.id in s.setsBySession }.map { it.date }
    val t = today()
    return Life.questions(QuestionInput(t, setting("s:plan_freq") as? String ?: "month", dao.overrides().first().filter { it.key.startsWith("q:") }.map { it.key.drop(2) }, moves.maxOrNull(), breaks(),
        dao.planDays(addDays(t, -7), addDays(t, 14)).first().map { PlanMark(it.date, it.type, it.status == "done" || it.status == "missed") }, (moves + listOfNotNull(s.goal.valid_from.ifEmpty { null })).minOrNull()))
}

/** Válasz egy kérdésre; visszaadja, mi történt. A terv csak igenre változik. */
suspend fun Repo.answer(key: String, value: String): String {
    val kind = key.substringBefore(':'); val date = key.substringAfter(':', "")
    setSetting("q:$key", value)
    return when {
        kind == "away" && value in setOf("ill", "break") -> { addBreak(today(), addDays(today(), Conf.n("return_days") - 1), "RETURN", if (value == "ill") "betegség után" else "szünet után"); "Rendben, fokozatosan térünk vissza." }
        kind == "missed" && value == "yes" -> if (reschedule()) "Átrendeztem a hetet." else "Erre a hétre már nem fér be jól, így inkább kihagyjuk."
        kind == "holiday" && value in setOf("OFF", "LIGHT") -> { addBreak(date, date, value, Life.holiday(date) ?: "ünnep"); "Átírtam a tervet az ünnepre." }
        else -> "Rendben, marad minden a terv szerint."
    }
}

// --- ételötletek: csak ajánlanak, semmit nem mentenek ---
suspend fun Repo.dayIdeas(seed: Long): IdeaDay? {
    val g = dao.goal().first(); val foods = dao.foods().first().map { it.data() }; val kcal = ideaKcal(g)
    return withContext(Dispatchers.Default) { Life.dayIdeas(foods, kcal, (g?.protein_g ?: 130).toDouble(), seed) }
}

suspend fun Repo.mealIdea(slot: String, seed: Long, exclude: Collection<String> = emptyList()): MealIdea? {
    val foods = dao.foods().first().map { it.data() }; val kcal = ideaKcal(dao.goal().first())
    return withContext(Dispatchers.Default) { Life.mealIdea(foods, slot, Life.slotKcal(slot, kcal), seed, exclude) }
}

private suspend fun Repo.ideaKcal(g: Goal?) = (g?.let { kcalTarget(it, dao.planDays(today(), today()).first().firstOrNull()) } ?: 2100).toDouble()
suspend fun Repo.logIdea(m: MealIdea, date: String = today()) = save(*m.items.map { FoodLog(date = date, slot = m.slot, food_id = it.foodId, grams = it.grams) }.toTypedArray())

// --- részletes adatok törlése ---
/** A megadott napoknál régebbi futások útvonala és másodperces adatai; az összesítők és jelentések megmaradnak. */
suspend fun Repo.purgeDetails(days: Int): Int {
    if (days <= 0) return 0
    val done = snapshot().metrics.filterValues { it.bestEfforts.isNotEmpty() || it.splits.isNotEmpty() }.keys
    // ha van PC, előbb fel kell érnie az adatnak
    val force = settings.value.serverUrl.isBlank()
    val n = dao.runs().first().filter { it.id in done && daysBetween(localDate(it.start_time), today()) > days }.sumOf { dao.dropPoints(it.id, force) }
    if (n > 0) withContext(Dispatchers.IO) { runCatching { db.openHelper.writableDatabase.execSQL("VACUUM") } }
    return n
}

suspend fun Repo.detailDeleted(runId: String) = dao.points(runId)?.data == ""

// --- Excel-terv ---
/** Beolvasott terv mentése. Ugyanaz a fájl újra beolvasva frissít, nem kettőz; az elvégzett napok maradnak. */
suspend fun Repo.importPlan(p: PlanFileData) = db.withTransaction {
    val s = snapshot(); val t = today()
    val known = s.exercises.values.filter { it.deleted == 0 }.associateBy { it.id }.toMutableMap()
    val names = known.values.map { ExerciseName(it.id, it.name, it.name_en) }
    val work = p.workouts.associate { it.code to it.items }
    val tpl = HashMap<Pair<String, Int>, String>()
    val stamps = HashMap<String, String>() // meglévő sor frissítésekor az új időbélyeg legyen a későbbi

    suspend fun template(code: String?, sets: Int?): String? {
        code ?: return null
        val items = work[code] ?: return dao.templates().first().let { a -> a.firstOrNull { it.name == code } ?: a.firstOrNull { it.id == uid("template", code) } }?.id
        val most = sets?.takeIf { it < items.maxOf { x -> x.sets } } ?: 0
        return tpl.getOrPut(code to most) {
            val id = uid("planfile", "workout:$code:$most")
            save(WorkoutTemplate(id, (if (code.length == 1) code else code.lowercase().replaceFirstChar { it.uppercase() }) + " edzés – " + if (most > 0) "könnyített ($most sorozat)" else "teljes", "Excel-tervből", updated_at = dao.template(id).first()?.updated_at.orEmpty()))
            val old = dao.templateItems(id).first()
            old.forEach { stamps[it.id] = it.updated_at }
            delete(*old.drop(items.size).toTypedArray())
            items.forEachIndexed { n, x ->
                val ex = PlanFile.matchExercise(x.name, names) ?: uid("planfile", "exercise:${PlanFile.fold(x.name)}").also { e ->
                    if (e !in known) { val row = Exercise(e, name = x.name, primary_muscles = "[]", secondary_muscles = "[]", equipment = "[]", pattern = "isolation", difficulty = 1, measure_type = if (x.timed) "time" else "reps", instructions = "[]", common_mistakes = "[]", is_custom = 1); save(row); known[e] = row }
                }
                val item = uid("planfile", "item:$id:$n")
                save(TemplateItem(item, id, ex, n, if (most > 0) minOf(x.sets, most) else x.sets, x.repMin, x.repMax, 2, if (known.getValue(ex).pattern in setOf("core", "isolation")) 90 else 120, null, x.note, updated_at = stamps[item].orEmpty()))
            }
            id
        }
    }

    val have = if (p.days.isEmpty()) emptyMap() else dao.planDays(p.days.minOf { it.date }, p.days.maxOf { it.date }).first().associateBy { it.date }
    for (d in p.days) {
        if (!PlanFile.usable(d, t) || have[d.date]?.status == "done") continue
        val run = d.run?.let { r -> PlanFile.runPlan(r, Planner.buildRun(r.kind, r.km ?: 5.0, Profile.paceZones(s.est5k()), s.bounds), d.text) }
        save(PlanDay(d.date, d.type!!, null, if (d.type == "WORKOUT" || d.workout != null) template(d.workout, d.maxSets) else null, run).row(have[d.date], 1).copy(status = if (d.done) "done" else ""))
    }

    // az ismert kód hozzávalókra bontva kerül be, a tervben írt kalóriára igazítva; az ismeretlen egy adagként
    val foods = dao.foods().first().associateBy { it.id }; val meals = p.meals.associateBy { it.code.lowercase() }
    val own = dao.mealTemplates().first().associateBy({ it.code.lowercase() }, { it.id }); val parts = dao.mealTemplateItems().first().groupBy { it.meal_template_id }
    val cache = HashMap<String, List<Pair<String, Double>>>()
    suspend fun portion(m: PlanMeal): List<Pair<String, Double>> {
        val its = own[m.code.lowercase()]?.let { parts[it] }.orEmpty().filter { it.food_id in foods }
        val k = its.sumOf { foods.getValue(it.food_id).kcal_100g * it.grams / 100 }
        if (k > 0 && kotlin.math.abs(k / m.kcal - 1) <= 0.2) return its.map { it.food_id to rnd(it.grams * m.kcal / k) }
        val id = uid("planfile", "food:${m.code}:${m.name}")
        save(Food(id, "${m.code} – ${m.name}", "saját terv", m.kcal, m.protein, source = "USER", default_portion_g = 100.0, portion_label = "100 g = 1 adag", allowed = 1, updated_at = foods[id]?.updated_at.orEmpty()))
        return listOf(id to 100.0)
    }
    for (d in p.days) {
        if (d.date >= t && d.meals.isNotEmpty()) {
            delete(*dao.plannedMeals(d.date, d.date).first().toTypedArray())
            for (x in d.meals) for ((f, g) in cache.getOrPut(x.code.lowercase()) { portion(meals.getValue(x.code.lowercase())) }) save(PlannedMeal(date = d.date, slot = x.slot, food_id = f, grams = g))
        }
        // amit az óra vagy kézzel már felvettünk, azt a táblázat nem írja felül
        if (d.date <= t && (d.steps != null || d.weight != null || d.bloat != null || d.note.isNotEmpty()))
            editDaily(d.date) { x -> x.copy(steps = x.steps?.takeIf { it > 0 } ?: d.steps, weight_kg = x.weight_kg?.takeIf { it > 0 } ?: d.weight, bloat_1_5 = x.bloat_1_5 ?: d.bloat, note = x.note.ifEmpty { d.note }) }
    }
}

/** Az összegzéshez: melyik hétre ugorjon a naptár a beolvasás után. */
fun PlanFileData.week(): String = monday(days.map { it.date }.filter { it >= today() }.minOrNull() ?: days.maxOfOrNull { it.date } ?: LocalDate.now().toString())
