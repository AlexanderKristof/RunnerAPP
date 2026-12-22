package hu.runnerapp.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import hu.runnerapp.core.At
import hu.runnerapp.core.Fact
import hu.runnerapp.core.Finding

/** A jelentés szakaszai, sorrendben. */
val SECTIONS = listOf("good" to "Ami jól ment", "improve" to "Amin javíts", "week" to "Hatás a hétre", "food" to "Evés", "next" to "Következő futás", "missing" to "Ezek az adatok hiányoznak")

@Composable
private fun TextLink(text: String, onClick: () -> Unit) =
    Text(text, Modifier.clip(MaterialTheme.shapes.small).clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)

/** Egy megállapítás: „Miért?” az indokláshoz, „Mutasd” a hozzá tartozó szakaszhoz. */
@Composable
fun FindingRow(f: Finding, onShow: ((At) -> Unit)? = null) {
    var open by rememberSaveable(f.rule, f.text) { mutableStateOf(false) }
    val d = LocalData.current
    val at = f.at
    val (icon, c) = when (f.severity) {
        "good" -> Icons.Rounded.CheckCircle to d.good; "warn" -> Icons.Rounded.Warning to d.warn; "alert" -> Icons.Rounded.Error to d.alert
        "num" -> Icons.Rounded.Tag to MaterialTheme.colorScheme.onSurfaceVariant; else -> Icons.Rounded.Info to d.blue
    }
    Row(Modifier.fillMaxWidth().padding(top = if (f.severity == "num") 0.dp else 4.dp)) {
        Icon(icon, when (f.severity) { "good" -> "Jó"; "warn" -> "Figyelem"; "alert" -> "Fontos"; "num" -> null; else -> "Infó" }, Modifier.padding(top = if (f.severity == "num") 9.dp else 1.dp).size(22.dp), tint = c)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val text: @Composable (Modifier) -> Unit = { m -> Text(f.text, m.then(if (at != null && onShow != null) Modifier.clickable { onShow(at) } else Modifier), style = MaterialTheme.typography.bodyLarge) }
            val links: @Composable () -> Unit = {
                if (f.why.isNotEmpty()) TextLink(if (open) "Bezárás" else "Miért?") { open = !open }
                if (at != null && onShow != null) TextLink("Mutasd") { onShow(at) }
            }
            // a számoknál egy sorban, hogy rövid maradjon a lista
            if (f.severity == "num") Row(verticalAlignment = Alignment.CenterVertically) { text(Modifier.weight(1f)); links() }
            else { text(Modifier.fillMaxWidth()); Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { links() } }
            AnimatedVisibility(open) { Box(Modifier.padding(bottom = 6.dp).fillMaxWidth().clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(10.dp)) { Muted(f.why) } }
        }
    }
}

@Composable
private fun More(n: Int, open: Boolean, onClick: () -> Unit) { if (n > 0) TextButton(onClick) { Text(if (open) "Kevesebb" else "Több megállapítás ($n)") } }

/** Megállapítások fontossági sorrendben; ami nem fért az elsők közé, gombnyomásra nyílik. */
@Composable
fun Findings(fs: List<Finding>, limit: Int = Int.MAX_VALUE, onShow: ((At) -> Unit)? = null) {
    var all by rememberSaveable { mutableStateOf(false) }
    val sorted = fs.sortedBy { it.section == "missing" }
    val top = sorted.filter { it.main }.take(limit)
    Column {
        top.forEach { FindingRow(it, onShow) }
        val rest = sorted - top.toSet()
        if (all) rest.forEach { FindingRow(it, onShow) }
        More(rest.size, all) { all = !all }
    }
}

/** Teljes jelentés: cím, számok, majd szakaszonként a megállapítások. week: gomb a „Hatás a hétre” rész alá. */
@Composable
fun ReportTile(title: String, numbers: List<Fact>, findings: List<Finding>, modifier: Modifier = Modifier, onShow: ((At) -> Unit)? = null, week: (@Composable () -> Unit)? = null) {
    var all by rememberSaveable { mutableStateOf(false) }
    Tile(modifier) {
        if (title.isNotEmpty()) Text(title, style = MaterialTheme.typography.titleLarge)
        if (numbers.isNotEmpty()) { Head("Számok"); Column { numbers.forEach { FindingRow(Finding("NUM", "num", it.text, it.why, at = it.at), onShow) } } }
        for ((code, name) in SECTIONS) {
            val xs = findings.filter { it.section == code && (all || it.main) }
            val button = week.takeIf { code == "week" }
            if (xs.isEmpty() && button == null) continue
            Head(name)
            Column { xs.forEach { FindingRow(it, onShow) } }
            button?.invoke()
        }
        More(findings.count { !it.main }, all) { all = !all }
    }
}

@Composable private fun Head(text: String) = Text(text, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
