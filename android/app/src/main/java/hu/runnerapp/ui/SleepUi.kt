package hu.runnerapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.core.*
import hu.runnerapp.data.*

fun Daily.night() = SleepDay(date, sleep_min, parse<SleepData>(sleep))

/** Hol akad el az alvás az órától idáig; a Health.sleepState() válaszából. */
fun sleepRoute(state: String) = when (state) {
    "none" -> "Alvás: a Health Connect nem érhető el."
    "perm" -> "Alvás: itt még nincs engedély az olvasására."
    "empty" -> "Alvás: a Samsung Health még nem adott át egy éjszakát sem. Ott a Beállítások → Health Connect alatt engedélyezd az Alvást."
    else -> "Alvás: rendben, az utolsó éjszaka ${huDate(state, true)}."
}

/** A mai éjszaka a kezdőlapon. */
@Composable
fun SleepTile(s: Snapshot) {
    val nav = LocalNav.current; val d = s.daily.firstOrNull { it.date == today() }; val n = Sleep.night(d?.night() ?: SleepDay())
    Tile(title = "Alvás", onClick = { nav.navigate("sleep") }) {
        val m = n.minutes
        if (m == null) Muted("A ma éjszakáról még nincs adat. Koppints ide a korábbiakért.")
        else {
            Text(Sleep.hm(m.toDouble()), style = MaterialTheme.typography.titleLarge)
            Text(listOfNotNull(n.label?.let { "$it · ${n.score} pont" }, n.start?.let { "$it–${n.end}" }).joinToString(" · ").ifEmpty { "Kézzel megadva." })
        }
    }
}

@Composable
private fun stageColors() = LocalData.current.let { d -> listOf(Triple("awake", "Ébren", d.orange), Triple("rem", "REM", d.aqua), Triple("light", "Könnyű", d.blue), Triple("deep", "Mély", LocalAccent.current.strong2)) }

/** Az éjszaka szakaszai sávokban, balról jobbra az idő. */
@Composable
private fun Hypnogram(z: SleepData) {
    val rows = stageColors().map { (k, t, c) -> Triple(t, c, z.stages.filter { it.s == k || (k == "light" && it.s == "sleep") }) }
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Az éjszaka szakaszai ${z.start.takeLast(5)} és ${z.end.takeLast(5)} között" }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { (_, c, xs) ->
            BoxWithConstraints(Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                val w = maxWidth; val all = z.minutes.coerceAtLeast(1)
                xs.forEach { x -> Box(Modifier.offset(x = w * (x.a.toFloat() / all)).width((w * ((x.b - x.a).toFloat() / all)).coerceAtLeast(2.dp)).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(c)) }
            }
        }
        Row { Muted(z.start.takeLast(5)); Spacer(Modifier.weight(1f)); Muted(z.end.takeLast(5)) }
    }
}

@Composable
private fun StageRow(color: Color, name: String, min: Int, of: Int) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(12.dp).clip(RoundedCornerShape(4.dp)).background(color)); Text(name, Modifier.weight(1f).padding(start = 10.dp))
    Text("${Sleep.hm(min.toDouble())} · ${rint(min * 100.0 / of.coerceAtLeast(1))}%", style = MaterialTheme.typography.titleSmall)
}

@Composable
fun SleepScreen() {
    val app = app(); val repo = app.repo; val nav = LocalNav.current; val ctx = LocalContext.current; val now = today()
    val all by repo.dao.daily().collectAsStateWithLifecycle(null)
    var date by rememberSaveable(now) { mutableStateOf(now) }
    val state by produceState<String?>(null, all) { value = app.health.sleepState() }
    val list = all ?: return; val by = list.associateBy { it.date }
    val config = LocalConfig.current
    val n = remember(list, date, config) { Sleep.night(by[date]?.night() ?: SleepDay()) }; val z = parse<SleepData>(by[date]?.sleep)
    Screen("Alvás") {
        item {
            Tile {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ date = addDays(date, -1) }) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Előző éjszaka") }
                    Text(if (date == now) "Az elmúlt éjszaka" else huDate(date, true), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
                    IconButton({ date = addDays(date, 1) }, enabled = date < now) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Következő éjszaka") }
                }
                val m = n.minutes
                if (m == null) {
                    Text("Erről az éjszakáról nincs adat.", style = MaterialTheme.typography.titleMedium)
                    Muted("Ha rajtad volt az óra, nyisd meg a Samsung Healtht, hogy átvegye az adatot. Ez néha csak órák múlva ér ide.")
                } else {
                    Text(Sleep.hm(m.toDouble()), style = MaterialTheme.typography.displaySmall)
                    n.label?.let { Text("$it · ${n.score} pont a 100-ból", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary) }
                    StatGrid(listOfNotNull(n.start?.let { it to "lefekvés" }, n.end?.let { it to "ébredés" }, n.wakes?.let { "$it" to "hosszabb ébredés" }, n.nap?.let { Sleep.hm(it.toDouble()) to "napközbeni alvás" }))
                    if (z != null && n.awake != null) Hypnogram(z)
                    val deep = n.deep
                    if (deep != null) stageColors().forEach { (k, t, c) -> StageRow(c, t, when (k) { "awake" -> n.awake!!; "rem" -> n.rem!!; "light" -> n.light!!; else -> deep }, n.inBed!!) }
                    else Muted(if (z == null) "Csak az alvás hossza ismert, ezért minőséget nem számolok." else "Az óra ehhez az éjszakához nem adott alvásszakaszokat.")
                }
            }
        }
        if (n.score != null) item {
            Tile(title = "Miből áll össze a pont?") {
                n.parts.forEach { p -> Progress(p.name, p.points.toDouble(), p.max.toDouble(), "pont", LocalData.current.blue); Muted(p.text) }
                Muted("Ez a RunnerAPP saját pontja, eltérhet a Samsung Health pontszámától. Az óra a szakaszokat becsli.")
            }
        }
        item {
            val s = remember(list, config) { Sleep.summary(SleepIn(now, list.map { it.night() })) }
            Tile(title = "Az utolsó két hét") {
                val days = (13 downTo 0).map { addDays(now, -it) }
                BarChart(days.map { huDate(it) to (by[it]?.sleep_min ?: 0) / 60.0 }, fmt = { "${num(it)} ó" }, color = LocalData.current.aqua, selected = days.indexOf(date).takeIf { it >= 0 }, onSelect = { date = days[it] })
                StatGrid(listOfNotNull(s.avg?.let { Sleep.hm(it.toDouble()) to "átlag" }, s.score?.let { "$it" to "átlagos pont" }, s.bed?.let { it to "lefekvés" }, s.wake?.let { it to "ébredés" }))
                s.tips.forEach { Text("•  ${it.text}") }
            }
        }
        item {
            Tile(title = "Az óra adatai") {
                Text(state?.let(::sleepRoute) ?: "Ellenőrzés…")
                TextButton({ nav.navigate("health") }) { Text("Engedélyek és frissítés") }
                if (state == "empty") TextButton({ runCatching { ctx.startActivity(HealthConnectClient.getHealthConnectManageDataIntent(ctx)) } }) { Text("Health Connect megnyitása") }
                TextButton({ nav.navigate("daily") }) { Text("Alvás megadása kézzel") }
            }
        }
    }
}
