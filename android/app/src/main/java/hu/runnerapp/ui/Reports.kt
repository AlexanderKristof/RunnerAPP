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
        if (rep.scope == "WORKOUT") workoutReport(rep) { nav.navigate("exercise/$it") }
    }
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
