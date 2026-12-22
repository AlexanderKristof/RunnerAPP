package hu.runnerapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.core.*
import hu.runnerapp.data.*

/** Tárolt Coach-jelentés: edzés, hét vagy hónap. */
@Composable
fun ReportScreen(id: String) {
    val repo = repo(); val nav = LocalNav.current
    val r by repo.dao.report(id).collectAsStateWithLifecycle(null)
    val rep = r
    val title = when (rep?.scope) { "WORKOUT" -> "Edzés összegzése"; "WEEK" -> "Heti jelentés"; "MONTH" -> "Havi jelentés"; else -> "Jelentés" }
    Screen(title) {
        if (rep == null) return@Screen
        item { Muted(huDate(rep.date, true)) }
        if (rep.scope == "WORKOUT") workoutReport(rep) { nav.navigate("exercise/$it") } else periodReport(rep)
        item { AiPart(rep) }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.periodReport(rep: CoachReport) {
    val r = parse<PeriodReport>(rep.findings) ?: return
    val m = r.metrics
    if (r.todo.isNotEmpty()) item { Tile(title = if (rep.scope == "WEEK") "Teendők a következő hétre" else "Teendők", color = MaterialTheme.colorScheme.primaryContainer) { r.todo.forEachIndexed { i, t -> Row { Text("${i + 1}.", Modifier.width(24.dp), style = MaterialTheme.typography.titleMedium); Text(t) } } } }
    item {
        Tile(title = "Terhelés") {
            StatGrid(listOf("${num(m.km)} km" to "futás (előtte ${num(m.kmPrev)})", "${m.runs}" to "futás", "${m.workouts}" to "edzés", "${num(m.volumeKg, 0)} kg" to "edzésvolumen", (m.acwr.ratio?.let { num(it, 2) } ?: "–") to "terhelési arány"))
            if (m.zonesS.sum() > 0) { val s = rememberSnapshot(); s?.let { ZonesDonut(m.zonesS, it.bounds) } }
        }
    }
    item { Tile(title = "Test és étrend") { StatGrid(listOfNotNull(m.weightAvg?.let { "${num(it)} kg" to "átlagsúly" }, m.weightChangeWeek?.let { "${if (it > 0) "+" else ""}${num(it, 2)} kg" to "hetente" }, m.kcalAvg?.let { num(it, 0) to "kcal naponta" }, m.proteinAvg?.let { "${num(it, 0)} g" to "fehérje naponta" }, m.restingHr?.let { num(it, 0) to "nyugalmi pulzus" }, m.sleepMin?.let { "${rint(it) / 60} ó ${rint(it) % 60} p" to "alvás" }, m.bloat?.let { num(it) to "puffadás (1–5)" }).ifEmpty { listOf("–" to "nincs napi adat") }) } }
    if (r.findings.isNotEmpty()) item { Tile(title = "Coach") { r.findings.forEach { FindingRow(it) } } }
}

private fun androidx.compose.foundation.lazy.LazyListScope.workoutReport(rep: CoachReport, onExercise: (String) -> Unit) {
    val m = parse<WorkoutMetrics>(rep.metrics) ?: return
    val fs = parse<List<Finding>>(rep.findings).orEmpty()
    item { Tile { StatGrid(listOf("${m.totalSets}" to "sorozat", "${num(m.volumeKg, 0)} kg" to "volumen", "${m.prs}" to "új rekord")) } }
    if (fs.isNotEmpty()) item { Tile(title = "Coach") { fs.forEach { FindingRow(it) } } }
    if (m.compare.isNotEmpty()) item {
        Tile(title = "A múltkorihoz képest") { m.compare.forEach { c -> ListRow(c.name, null, trailing = { Text(c.pct?.let { (if (it > 0) "+" else "") + num(it) + "%" } ?: "–", style = MaterialTheme.typography.titleMedium) }) { onExercise(c.exerciseId) } } }
    }
    if (m.suggestions.isNotEmpty()) item { Tile(title = "Legközelebb") { m.suggestions.forEach { s -> Column(Modifier.padding(vertical = 4.dp)) { Text(s.name, style = MaterialTheme.typography.titleSmall); Text(s.text); Muted(s.why) } } } }
    item {
        val d = LocalData.current; val hi = m.muscleSets.values.maxOrNull() ?: 1.0
        Tile(title = "Volumen izomcsoportonként") {
            MuscleMap(color = { x -> m.muscleSets[x]?.let { d.ramp[((it / hi) * 4).toInt().coerceIn(0, 4)] } })
            m.muscleSets.entries.sortedByDescending { it.value }.forEach { (k, v) -> Row { Text(MUSCLES[k] ?: k, Modifier.weight(1f)); Text("${num(v)} sorozat") } }
        }
    }
}
