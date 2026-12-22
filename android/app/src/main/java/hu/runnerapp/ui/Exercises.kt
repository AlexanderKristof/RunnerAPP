package hu.runnerapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Accessibility
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.core.*
import hu.runnerapp.data.*
import java.text.Normalizer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/** Ékezet és kis-nagybetű nélküli kereséshez. */
fun String.fold(): String = Normalizer.normalize(lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
fun matches(query: String, vararg fields: String): Boolean { val t = fields.joinToString(" ").fold(); return query.fold().split(' ').all { it in t } }

fun hu(muscles: String) = strings(muscles).joinToString(", ") { MUSCLES[it] ?: it }

@Composable fun PoseThumb(e: Exercise?, size: Int = 56) = Box(Modifier.size(size.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh), Alignment.Center) { if (e != null) PoseView(e.anim, Modifier.fillMaxSize().padding(4.dp), false) }

/** Azonos mozgásminta és közös fő izom, a saját eszközökkel; a leghasonlóbb elöl. */
fun alternatives(e: Exercise, all: List<Exercise>, owned: Set<String>): List<Exercise> {
    val m = strings(e.primary_muscles).toSet()
    return all.filter { x -> x.id != e.id && x.pattern == e.pattern && strings(x.equipment).all { it in owned } && strings(x.primary_muscles).any { it in m } }
        .sortedWith(compareBy({ x -> -strings(x.primary_muscles).count { it in m } * 2 + strings(x.primary_muscles).count { it !in m } }, { kotlin.math.abs(it.difficulty - e.difficulty) }, { it.name }))
}

/** Szűrhető lista; a könyvtár képernyő és a gyakorlatválasztó közös része. */
class ExerciseFilter {
    var q by mutableStateOf(""); var owned by mutableStateOf(true); var pattern by mutableStateOf<String?>(null); var muscle by mutableStateOf<String?>(null); var map by mutableStateOf(false)
    fun apply(all: List<Exercise>, own: Set<String>) = all.filter { e ->
        (!owned || strings(e.equipment).all { it in own }) && (pattern == null || e.pattern == pattern) && (muscle == null || muscle in strings(e.primary_muscles)) && (q.isBlank() || matches(q, e.name, e.name_en, hu(e.primary_muscles)))
    }
}

private fun Cells.exerciseList(f: ExerciseFilter, all: List<Exercise>, own: Set<String>, onClick: (Exercise) -> Unit) {
    item {
        OutlinedTextField(f.q, { f.q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Keresés név vagy izom szerint") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = MaterialTheme.shapes.large,
            trailingIcon = { if (f.q.isNotEmpty()) IconButton({ f.q = "" }) { Icon(Icons.Rounded.Close, "Törlés") } })
    }
    item {
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(f.owned, { f.owned = !f.owned }, { Text("Csak ami otthon van") })
                FilterChip(f.map || f.muscle != null, { f.map = !f.map; if (!f.map) f.muscle = null }, { Text(f.muscle?.let { MUSCLES[it] } ?: "Izomtérkép") }, leadingIcon = { Icon(Icons.Rounded.Accessibility, null, Modifier.size(18.dp)) })
            }
            ChipRow(PATTERNS.toList(), { f.pattern == it }) { f.pattern = if (f.pattern == it) null else it }
        }
    }
    if (f.map) item { Tile { val c = LocalData.current.orange; Muted("Koppints egy izomra."); MuscleMap(color = { if (it == f.muscle) c else null }) { m -> f.muscle = if (f.muscle == m) null else m } } }
    val list = f.apply(all, own)
    item { Muted("${list.size} gyakorlat") }
    if (list.isEmpty()) item { Empty(Icons.Rounded.SearchOff, "Nincs találat", "Próbálj kevesebb szűrőt, vagy kapcsold ki a „Csak ami otthon van” szűrést.") }
    items(list, { it.id }) { e -> ListRow(e.name, hu(e.primary_muscles), { PoseThumb(e) }) { onClick(e) } }
}

@Composable
fun ExerciseLibrary() {
    val dao = repo().dao; val nav = LocalNav.current
    val all by dao.exercises().collectAsStateWithLifecycle(emptyList())
    val eq by dao.equipment().collectAsStateWithLifecycle(emptyList())
    val f = remember { ExerciseFilter() }
    Screen("Gyakorlatok", fab = { ExtendedFloatingActionButton({ Text("Saját gyakorlat") }, { Icon(Icons.Rounded.Add, null) }, { nav.navigate("exercise_edit/new") }) }) {
        exerciseList(f, all, eq.filter { it.owned != 0 }.map { it.code }.toSet()) { nav.navigate("exercise/${it.id}") }
    }
}

@Composable
fun ExercisePicker(onDismiss: () -> Unit, onPick: (Exercise) -> Unit) {
    val dao = repo().dao
    val all by dao.exercises().collectAsStateWithLifecycle(emptyList())
    val eq by dao.equipment().collectAsStateWithLifecycle(emptyList())
    val f = remember { ExerciseFilter() }
    Sheet(onDismiss, false) {
        Text("Gyakorlat hozzáadása", style = MaterialTheme.typography.titleLarge)
        CardGrid(Modifier.fillMaxHeight(0.85f), padding = PaddingValues(bottom = 24.dp), maxColumns = 1) { exerciseList(f, all, eq.filter { it.owned != 0 }.map { it.code }.toSet()) { onPick(it); onDismiss() } }
    }
}

@Composable
fun SwapSheet(e: Exercise, onDismiss: () -> Unit, onPick: (Exercise) -> Unit) {
    val dao = repo().dao
    val all by dao.exercises().collectAsStateWithLifecycle(emptyList())
    val eq by dao.equipment().collectAsStateWithLifecycle(emptyList())
    val alts = alternatives(e, all, eq.filter { it.owned != 0 }.map { it.code }.toSet())
    Sheet(onDismiss, false) {
        Text("${e.name} helyett", style = MaterialTheme.typography.titleLarge)
        if (alts.isEmpty()) Muted("A saját eszközeiddel nincs hasonló gyakorlat. A Profil képernyőn adhatsz hozzá eszközt.")
        else androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxHeight(0.7f)) { items(alts) { a -> ListRow(a.name, hu(a.primary_muscles), { PoseThumb(a) }) { onPick(a); onDismiss() } } }
    }
}

private val CAUTION = mapOf("térd" to setOf("squat"), "combhajlító" to setOf("hinge"), "váll" to setOf("v_push", "v_pull"), "hát" to setOf("hinge"))

class SessionStat(val date: String, val stats: SetStats, val sets: List<SetData>)

@Composable
fun rememberStats(e: Exercise?): List<SessionStat> {
    val dao = repo().dao
    val sessions by dao.sessions().collectAsStateWithLifecycle(emptyList())
    val sets by dao.allSets().collectAsStateWithLifecycle(emptyList())
    return remember(e, sessions, sets) {
        if (e == null) emptyList() else sets.filter { it.exercise_id == e.id }.groupBy { it.session_id }.mapNotNull { (sid, ss) -> sessions.firstOrNull { it.id == sid }?.let { s -> ss.sortedBy { it.set_no }.map { it.core() }.let { SessionStat(s.date, Strength.stats(it, e.measure_type), it) } } }.sortedBy { it.date }
    }
}

fun SetData.text(measure: String) = when (measure) {
    "time" -> "${durationS ?: 0} mp"
    "distance" -> "${num(distanceM ?: 0.0, 0)} m"
    else -> "${reps ?: 0}" + if ((weightKg ?: 0.0) > 0) " × ${num(weightKg!!)} kg" else ""
}

@Composable
fun ExerciseScreen(id: String) {
    val repo = repo(); val nav = LocalNav.current
    val all by repo.dao.exercises().collectAsStateWithLifecycle(emptyList())
    val profile by repo.dao.profile().collectAsStateWithLifecycle(null)
    val e = all.firstOrNull { it.id == id }
    val stats = rememberStats(e)
    var play by rememberSaveable { mutableStateOf(true) }
    val d = LocalData.current
    Screen(e?.name.orEmpty(), actions = { if (e != null) IconButton({ nav.navigate("exercise_edit/$id") }) { Icon(Icons.Rounded.Edit, "Szerkesztés") } }) {
        if (e == null) return@Screen
        item { Tile(onClick = { play = !play }) { PoseView(e.anim, Modifier.fillMaxWidth().height(220.dp), play); Muted(if (play) "Koppints a megállításhoz" else "Koppints a lejátszáshoz") } }
        val warn = parse<Injuries>(profile?.injuries)?.points.orEmpty().filter { e.pattern in CAUTION[it].orEmpty() }
        if (warn.isNotEmpty()) item { Tile(color = MaterialTheme.colorScheme.tertiaryContainer) { Text("A profilodban ezt jelölted: ${warn.joinToString()}. Ez a gyakorlat terheli, ezért könnyen kezdj, és fájdalomnál hagyd abba.") } }
        item {
            Tile(title = "Kivitelezés") {
                strings(e.instructions).forEachIndexed { i, s -> Row { Text("${i + 1}.", Modifier.width(26.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium); Text(s, style = MaterialTheme.typography.bodyLarge) } }
                val m = strings(e.common_mistakes)
                if (m.isNotEmpty()) { Text("Gyakori hibák", style = MaterialTheme.typography.titleMedium); m.forEach { Text("•  $it") } }
            }
        }
        item {
            Tile(title = "Izmok") {
                val p = strings(e.primary_muscles); val s = strings(e.secondary_muscles)
                MuscleMap(color = { if (it in p) d.orange else if (it in s) d.orange.copy(alpha = 0.4f) else null })
                LegendItem(d.orange, "Fő: ${hu(e.primary_muscles)}")
                if (s.isNotEmpty()) LegendItem(d.orange.copy(alpha = 0.4f), "Segítő: ${hu(e.secondary_muscles)}")
                Muted("${PATTERNS[e.pattern]} · nehézség ${e.difficulty}/3" + if (e.unilateral != 0) " · oldalanként végezd" else "")
            }
        }
        item {
            Tile(title = "Fejlődés") {
                if (stats.isEmpty()) Muted("Az első naplózott sorozat után itt látod a rekordjaidat és a fejlődésed.")
                else {
                    val weighted = e.measure_type == "weight" && stats.any { it.stats.volumeKg > 0 }
                    var show by rememberSaveable { mutableStateOf(if (weighted) "rm" else "best") }
                    val best = stats.maxOf { it.stats.best }
                    StatGrid(listOfNotNull((if (weighted) "${num(best)} kg" else stats.maxBy { it.stats.best }.sets.maxBy { (it.reps ?: 0) + (it.durationS ?: 0) + (it.distanceM ?: 0.0) }.text(e.measure_type)) to if (weighted) "becsült 1RM" else "legjobb sorozat",
                        if (weighted) "${stats.maxOf { it.stats.bestReps }}" to "legtöbb ismétlés" else null, "${stats.size}" to "alkalom"))
                    ChipRow(listOfNotNull(if (weighted) "rm" to "1RM" else null, if (weighted) "weight" to "Súly" else null, "best" to if (e.measure_type == "time") "Leghosszabb" else "Ismétlés", "vol" to if (weighted) "Volumen" else "Összesen"), { show == it }) { show = it }
                    val v: (SessionStat) -> Double? = { s -> when (show) { "rm" -> s.stats.e1rm; "weight" -> s.stats.bestWeight.takeIf { it > 0 }; "vol" -> s.stats.score; else -> if (weighted) s.stats.bestReps.toDouble() else s.stats.best } }
                    LineChart(listOf(Line("érték", stats.map { epoch(it.date) to v(it) }, d.blue, dots = true)), xFmt = epochFmt, yFmt = { num(it) }, xDates = true)
                }
            }
        }
        if (stats.isNotEmpty()) item { Tile(title = "Korábbi alkalmak") { stats.takeLast(8).reversed().forEach { s -> Row { Text(huDate(s.date), Modifier.width(110.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(s.sets.joinToString(" · ") { it.text(e.measure_type) }) } } } }
    }
}

@Composable
fun ExerciseEdit(id: String) {
    val repo = repo(); val nav = LocalNav.current; val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    val eq by repo.dao.equipment().collectAsStateWithLifecycle(emptyList())
    val src by produceState<Exercise?>(null) { value = if (id == "new") Exercise(pattern = "h_push", measure_type = "reps", difficulty = 1, is_custom = 1, anim = "", equipment = "[\"bodyweight\"]") else repo.dao.exercise(id) }
    val e = src ?: return
    var name by remember { mutableStateOf(e.name) }; var pattern by remember { mutableStateOf(e.pattern) }; var measure by remember { mutableStateOf(e.measure_type) }; var diff by remember { mutableIntStateOf(e.difficulty) }
    var uni by remember { mutableStateOf(e.unilateral != 0) }; var steps by remember { mutableStateOf(strings(e.instructions).joinToString("\n")) }; var bad by remember { mutableStateOf(strings(e.common_mistakes).joinToString("\n")) }
    val prim = remember { mutableStateListOf(*strings(e.primary_muscles).toTypedArray()) }; val sec = remember { mutableStateListOf(*strings(e.secondary_muscles).toTypedArray()) }; val gear = remember { mutableStateListOf(*strings(e.equipment).toTypedArray()) }
    var ask by remember { mutableStateOf(false) }
    Screen(if (id == "new") "Saját gyakorlat" else "Gyakorlat szerkesztése", actions = { if (e.is_custom != 0 && id != "new") IconButton({ ask = true }) { Icon(Icons.Rounded.Delete, "Törlés") } }, bottom = {
        Box(Modifier.navigationBarsPadding().padding(16.dp, 8.dp)) { BigButton("Mentés") {
            if (name.isBlank() || prim.isEmpty()) snack("Adj meg nevet és legalább egy fő izmot.") else scope.launch {
                fun list(s: String) = CoreJson.encodeToString(s.lines().map { it.trim() }.filter { it.isNotEmpty() })
                // saját gyakorlatnál a mozgásminta egy jellemző animációját mutatjuk
                val anim = e.anim.ifEmpty { repo.dao.exercises().first().firstOrNull { x -> x.pattern == pattern && x.is_custom == 0 && strings(x.primary_muscles).any { it in prim } }?.anim.orEmpty() }
                repo.save(e.copy(name = name.trim(), pattern = pattern, measure_type = measure, difficulty = diff, unilateral = if (uni) 1 else 0, instructions = list(steps), common_mistakes = list(bad), anim = anim,
                    primary_muscles = CoreJson.encodeToString(prim.toList()), secondary_muscles = CoreJson.encodeToString(sec.filter { it !in prim }), equipment = CoreJson.encodeToString(gear.toList())))
                nav.popBackStack()
            }
        } }
    }) {
        item { TextIn(name, "Név") { name = it } }
        item { Tile(title = "Fő izmok") { ChipFlow(MUSCLES.toList(), { it in prim }) { if (!prim.remove(it)) prim += it } } }
        item { Tile(title = "Segítő izmok") { ChipFlow(MUSCLES.filter { it.key !in prim }.toList(), { it in sec }) { if (!sec.remove(it)) sec += it } } }
        item { Tile(title = "Mozgásminta") { ChipFlow(PATTERNS.toList(), { pattern == it }) { pattern = it } } }
        item { Tile(title = "Eszköz") { ChipFlow(eq.map { it.code to it.name }, { it in gear }) { if (!gear.remove(it)) gear += it } } }
        item { Tile(title = "Mérés és nehézség") { ChipFlow(MEASURES.toList(), { measure == it }) { measure = it }; ChipRow(listOf(1 to "Kezdő", 2 to "Középhaladó", 3 to "Haladó"), { diff == it }) { diff = it }; SwitchRow("Oldalanként végezzük", checked = uni) { uni = it } } }
        item { TextIn(steps, "Kivitelezés, soronként egy lépés", lines = 4) { steps = it } }
        item { TextIn(bad, "Gyakori hibák, soronként egy", lines = 2) { bad = it } }
    }
    if (ask) Confirm("Törlöd a gyakorlatot?", "A korábbi naplózott sorozatok megmaradnak, de név nélkül.", "Törlés", { ask = false }) { scope.launch { repo.delete(e); nav.popBackStack("library", false) } }
}
