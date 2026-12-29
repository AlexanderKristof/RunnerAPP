package hu.runnerapp.data

import hu.runnerapp.App
import hu.runnerapp.core.*
import hu.runnerapp.track.RecState
import hu.runnerapp.track.Recorder
import hu.runnerapp.ui.pace
import hu.runnerapp.ui.typeHu
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first

const val SAID = "Bemondva"

/** Kimondott, még el nem mentett edzés. */
data class WorkDraft(val date: String, val templateId: String?, val name: String?, val minutes: Int?, val items: List<Pair<Exercise, List<WorkSet>>>, val unknown: List<String> = emptyList(), /** A számok a legutóbbi alkalomból valók, nem a tervből. */ val fromLast: Boolean = false) {
    private fun amount(s: List<WorkSet>): String {
        val a = s.first(); val same = s.all { it.reps == a.reps }
        return listOfNotNull("${s.size} sorozat", if (a.reps == null) null else if (same) "${a.reps} ismétlés" else s.joinToString(", ") { "${it.reps}" } + " ismétlés", a.durationS?.let { if (it >= 60 && it % 60 == 0) "${it / 60} perc" else "$it másodperc" }, a.distanceM?.let { "${num(it, 0)} méter" }, a.weightKg?.takeIf { it > 0 }?.let { "${num(it)} kiló" }).joinToString(", ")
    }
    val lines get() = items.map { (e, s) -> "${e.name}: ${amount(s)}" }
    private val day get() = when (date) { today() -> "Mai"; addDays(today(), -1) -> "Tegnapi"; else -> "Tegnapelőtti" }
    val title get() = "$day edzés" + (name?.let { ": $it" } ?: "") + (minutes?.let { ", $it perc" } ?: "")
    val reply get() = "$title. " + (if (name != null && items.size > 3) "${items.size} gyakorlat, ${items.sumOf { it.second.size }} sorozat, ${if (fromLast) "a legutóbbi számaiddal" else "a terv szerinti számokkal"}." else lines.joinToString(". ") + ".") +
        (if (unknown.isEmpty()) "" else " Ezt nem ismertem fel: ${unknown.joinToString(", ")}.") + " Mehet?"
}

private fun WorkoutSet.said() = WorkSet(reps, weight_kg, duration_s, distance_m)

/** A mondatból edzés: vázlat, vagy a válasz, ha nincs mit beírni; mindkettő null, ha a mondat nem edzésről szólt. old: a még jóvá nem hagyott vázlat, amit kiegészít vagy javít. */
suspend fun Repo.hearWork(text: String, old: WorkDraft? = null): Pair<WorkDraft?, String?> {
    val s = snapshot(); val dates = (0..2).map { addDays(today(), -it) }
    val plan = dates.flatMap { d -> dao.planDays(d, d).first() }.filter { it.type != "REST" && it.template_id != null }.associateBy { it.date }
    val mine = plan.values.flatMap { dao.templateItems(it.template_id!!).first() }.map { it.exercise_id } + s.sets.map { it.exercise_id }
    val w = WorkTalk.parse(WorkIn(text, s.exercises.values.filter { it.deleted == 0 }.map { TalkExercise(it.id, it.name, it.name_en, it.measure_type) }, mine.distinct()))
    if (w.kind.isEmpty()) return null to null
    val date = if (old != null && w.day == 0) old.date else addDays(today(), w.day); val p = plan[date]; val its = p?.let { dao.templateItems(it.template_id!!).first() }.orEmpty().sortedBy { it.position }
    fun last(id: String) = history(s, id, null).lastOrNull()?.second.orEmpty().map { it.said() }
    if (w.kind == "done") {
        if (p == null || its.isEmpty()) return null to "Erre a napra nincs edzés a tervben. Mondd el, mit csináltál, például: fekvőtámasz háromszor tizenkettő."
        if (s.sessions.any { it.date == date && it.template_id == p.template_id && it.id in s.setsBySession && !it.end_time.isNullOrEmpty() }) return null to "Ez az edzés már be van írva, szép munka!"
        val rows = its.mapNotNull { i -> s.exercises[i.exercise_id]?.let { e -> e to WorkTalk.planned(PlannedIn(PlanItem(i.sets, i.rep_min, i.rep_max), last(e.id), e.measure_type)) } }
        return WorkDraft(date, p.template_id, dao.template(p.template_id!!).first()?.name, w.minutes, rows, fromLast = its.all { last(it.exercise_id).isNotEmpty() }) to null
    }
    val rows = w.items.filter { it.id != null }.map { i ->
        val e = s.exercises.getValue(i.id!!); val was = last(e.id); val goal = its.firstOrNull { it.exercise_id == e.id }?.let { PlanItem(it.sets, it.rep_min, it.rep_max) } ?: PlanItem(i.sets.size, 0, 0); val spare = WorkTalk.planned(PlannedIn(goal, was, e.measure_type))
        e to i.sets.mapIndexed { n, x -> val y = spare[minOf(n, spare.lastIndex)]; (if (x.reps == null && x.durationS == null && x.distanceM == null) y.copy(weightKg = x.weightKg ?: y.weightKg) else x).let { if (it.weightKg == null && e.measure_type == "weight") it.copy(weightKg = y.weightKg) else it } }
    }
    val bad = w.items.filter { it.id == null }.map { it.said }
    if (old != null) { val new = rows.associateBy { it.first.id }; return old.copy(items = old.items.map { new[it.first.id] ?: it } + rows.filter { r -> old.items.none { it.first.id == r.first.id } }, unknown = bad, minutes = w.minutes ?: old.minutes) to null }
    // a terv edzése, ha legalább a gyakorlatai felét felsorolta
    val fits = its.isNotEmpty() && rows.count { r -> its.any { it.exercise_id == r.first.id } } * 2 >= its.size
    return WorkDraft(date, p?.template_id.takeIf { fits }, null, w.minutes, rows, bad) to null
}

/** Ugyanabba a naplóba menti, ahová a kézi edzés kerül. A nap bemondott gyakorlatai egy edzésbe gyűlnek, a folyamatban lévő edzéshez pedig hozzáíródnak. */
suspend fun Repo.saveWork(d: WorkDraft): String {
    val all = dao.sessions().first().filter { it.date == d.date }; val open = all.firstOrNull { it.end_time.isNullOrEmpty() }
    val end = if (d.date == today()) nowIso() else ISO_UTC.format(LocalDate.parse(d.date).atTime(18, 0).atZone(ZoneId.systemDefault()).toInstant())
    val ses = open ?: all.firstOrNull { it.note == SAID && it.template_id == null && d.name == null }?.let { if (d.templateId != null) it.copy(template_id = d.templateId) else it }
        ?: WorkoutSession(date = d.date, template_id = d.templateId, start_time = ISO_UTC.format(parseInstant(end).minusSeconds((d.minutes ?: 0) * 60L)), end_time = end, note = SAID)
    val had = dao.sets(ses.id).first(); if (ses !== open) save(ses)
    save(*d.items.flatMap { (e, ss) -> val from = had.filter { it.exercise_id == e.id }.maxOfOrNull { it.set_no } ?: 0; ss.mapIndexed { i, x -> WorkoutSet(session_id = ses.id, exercise_id = e.id, set_no = from + i + 1, reps = x.reps, weight_kg = x.weightKg, duration_s = x.durationS, distance_m = x.distanceM) } }.toTypedArray())
    if (ses !== open) finishWorkout(ses.id, d.templateId != null)
    return if (ses === open) "Beírtam a folyamatban lévő edzésedbe." else "Beírtam. Szép munka!"
}

private fun minutes(s: WorkoutSession) = s.end_time?.takeIf { it.isNotEmpty() }?.let { Duration.between(parseInstant(s.start_time), parseInstant(it)).toMillis() / 60000.0 }

/** Mennyi időt vesz el a napból a tervezett edzés, öltözéssel együtt; null, ha nincs mit számolni. */
suspend fun Repo.timeNeed(p: PlanRow?): TimeNeed? {
    if (p == null || p.type == "REST") return null
    val run = if (p.type == "RUN") parse<RunPlan>(p.run_plan) else null; val ex = dao.exercises().first().associateBy { it.id }
    val items = p.template_id?.let { dao.templateItems(it).first() }.orEmpty().map { i -> val e = ex[i.exercise_id]; NeedItem(i.sets, i.rep_min, i.rep_max, i.rest_s, e?.measure_type ?: "reps", e?.unilateral == 1) }
    val past = if (p.template_id == null) emptyList() else dao.sessions().first().filter { it.template_id == p.template_id }.sortedBy { it.start_time }.mapNotNull(::minutes)
    return WorkTalk.need(NeedIn(items, past, run?.distanceKm, run?.pace))
}

fun TimeNeed.text(run: Boolean) = "${if (measured) "Általában" else "Kb."} $train perc ${if (run) "futás" else "edzés"}, öltözéssel együtt $low–$high perc."

/** Az utóbbi négy hét átlagai; null, ha még nincs miből számolni. */
suspend fun Repo.typicalTime(): String? {
    val from = addDays(today(), -28); val s = snapshot()
    val w = s.sessions.filter { it.date >= from && it.id in s.setsBySession }.mapNotNull(::minutes).filter { it in 5.0..240.0 }; val r = s.runs.filter { localDate(it.start_time) >= from }.map { it.duration_s / 60 }
    return listOfNotNull(if (w.isEmpty()) null else "egy edzésed átlagosan ${num(w.average(), 0)} perc", if (r.isEmpty()) null else "egy futásod átlagosan ${num(r.average(), 0)} perc").takeIf { it.isNotEmpty() }?.let { "Az utóbbi négy hétben ${it.joinToString(", ")} volt." }
}

/** Futás közbeni kérések: állás, szünet, folytatás. null: nem ilyen volt a mondat. */
object RunTalk {
    fun active(app: App) = app.recorder.flow.value.state != RecState.IDLE
    private fun has(s: String, r: String) = Regex("\\b(?:$r)").containsMatchIn(s)

    suspend fun of(app: App, text: String): String? {
        val x = app.recorder.flow.value; if (x.state == RecState.IDLE) return null; val s = PlanFile.fold(text)
        return when {
            has(s, "fejezd be|allitsd le|vege\\b|mentsd el") -> "A futást a piros gombbal zárd le, hogy véletlenül se álljon le."
            has(s, "folytat|mehetunk|megyek tovabb|indulhat") -> if (x.state == RecState.PAUSED) { app.recorder.resume(); "Megy tovább a mérés." } else "Most is megy a mérés."
            has(s, "szunet|allj\\b|allitsd meg|megallok|megalltam|varj\\b") -> if (x.state == RecState.PAUSED) "Már szünetel a mérés." else { app.recorder.pause(); "Szünet. Szólj, ha folytatod." }
            has(s, "hol tartok|hogy allok|allas|mennyit futottam|mennyi van|mennyi meg|mennyi ideje|mennyit mentem|hany kilometer|hany perc|temp|milyen gyors") -> status(app)
            else -> null
        }
    }

    suspend fun status(app: App): String {
        val x = app.recorder.flow.value; val t = x.track; val km = t.distanceM / 1000
        val left = if (Conf.isRun(x.type.ifEmpty { "EASY" })) app.repo.dao.planDays(today(), today()).first().firstOrNull { it.type == "RUN" && it.status != "done" }?.let { parse<RunPlan>(it.run_plan)?.distanceKm }?.minus(km) else null
        return "${num(km, 1)} kilométer, ${Recorder.say(t.activeS)}." + (t.avgPace?.let { " Átlagtempó ${pace(it)}." } ?: "") + (t.currentPace?.let { " Most ${pace(it)}." } ?: "") + (left?.let { if (it > 0.05) " Még ${num(it, 1)} kilométer van hátra." else " A mai táv megvan, szép munka!" } ?: "")
    }
}
