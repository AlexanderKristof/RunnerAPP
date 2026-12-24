package hu.runnerapp.data

import hu.runnerapp.core.CoreJson
import hu.runnerapp.core.MealTalk
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable

/** Egy értékelt kérdés és válasz. heard: ahogy a felismerő értette, meant: ahogy te mondtad, kind: melyik beépített válasz szólt ("" – a helyi modell). */
@Serializable data class Taught(val t: String, val heard: String, val meant: String, val answer: String = "", val rate: String = "", val kind: String = "", /** A kért hosszabb válasz már jó volt. */ val ok: Boolean = false)

const val GOOD = "yes"
const val BAD = "no"
const val MORE = "more"
private const val KEY = "brain:"

/** A legújabb elöl. A közös beállítások között utazik, így a PC-n futó modell is ezekből tanul. */
suspend fun Repo.taught(): List<Pair<String, Taught>> = dao.overrides().first().filter { it.key.startsWith(KEY) }.mapNotNull { r -> parse<Taught>(r.value)?.let { r.id to it } }.sortedByDescending { it.second.t }
suspend fun Repo.teach(c: Taught) { val k = KEY + c.t; save(SettingRow(uid("setting", k), k, CoreJson.encodeToString(Taught.serializer(), c), updated_at = dao.overrides().first().firstOrNull { it.key == k }?.updated_at.orEmpty())) }

private fun same(s: String) = Regex("[\\p{L}\\d]+").findAll(s).joinToString(" ") { MealTalk.key(it.value) }
/** Amit egyszer már kijavítottál, azt legközelebb magától javítja; csak a teljesen egyező mondatot. */
fun List<Pair<String, Taught>>.fix(text: String): String = same(text).let { k -> firstOrNull { it.second.heard != it.second.meant && it.second.meant.isNotBlank() && same(it.second.heard) == k }?.second?.meant ?: text }
/** A beépített válasz legutóbbi értékelése; ha nem volt elég, a modell válaszol helyette. */
fun List<Pair<String, Taught>>.wish(kind: String): String? = firstOrNull { it.second.kind == kind }?.second?.rate?.takeIf { it == BAD || it == MORE }
suspend fun Repo.forget(id: String) { dao.overrides().first().firstOrNull { it.id == id }?.let { delete(it) } }
