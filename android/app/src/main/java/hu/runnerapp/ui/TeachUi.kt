package hu.runnerapp.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import hu.runnerapp.data.*
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val TRY = listOf("Hogy haladok a futással?", "Mit egyek vacsorára?", "Fáradt vagyok, menjek ma edzeni?", "Mennyi fehérje van még hátra?", "Miért fontos a könnyű futás?", "Mire figyeljek a következő futásnál?")
private enum class Step { START, UNDERSTOOD, FIX, THINK, ANSWER, DONE }

/** Tanítás: felmondás, „ezt értettem?”, válasz, értékelés. Semmit nem állít be, csak megmutatja, mit válaszolna. */
@Composable
fun TeachTile() = Tile(title = "Tanítsd az asszisztenst") {
    val app = app(); val repo = app.repo; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(Step.START) }; var on by remember { mutableStateOf(false) }; var live by remember { mutableStateOf("") }; var error by remember { mutableStateOf("") }
    var other by remember { mutableStateOf(false) }; val p by app.settings.flow.collectAsState()
    var heard by remember { mutableStateOf("") }; var meant by remember { mutableStateOf("") }; var answer by remember { mutableStateOf("") }; var kind by remember { mutableStateOf("") }; var card by remember { mutableStateOf<Taught?>(null) }

    fun listen() { on = true; error = ""; other = false; live = ""; Wake.hold("teachtab", true); scope.launch { try {
        Wake.free(); val h = Ear.hear(ctx, app.settings.value.earLocal) { live = it }
        if (h.text.isNotBlank()) { if (step != Step.FIX || heard.isBlank()) heard = h.text; meant = repo.taught().fix(h.text); step = Step.UNDERSTOOD } else { error = h.error.orEmpty(); other = h.local }
    } finally { on = false; Wake.hold("teachtab", false) } } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) listen() else error = "A mikrofon nincs engedélyezve, de be is írhatod." }
    fun mic() { if (on) Ear.finish() else if (Ear.allowed(ctx) || Ear.fake != null) listen() else ask.launch(Manifest.permission.RECORD_AUDIO) }
    DisposableEffect(Unit) { onDispose { Wake.hold("teachtab", false) } }

    fun reply() { if (heard.isBlank()) heard = meant; step = Step.THINK; error = ""; card = null; scope.launch {
        val a = Assist(app, far = true, trial = true); a.hear(meant); answer = a.reply; kind = a.kind
        if (a.failed) { error = a.reply; step = Step.UNDERSTOOD } else step = Step.ANSWER
    } }
    /** Másik vagy bővebb válasz a helyi modelltől. */
    fun again(more: Boolean) { step = Step.THINK; error = ""; scope.launch {
        val r = app.sync.ask(meant, more, answer)
        if (r.text == null) { error = r.error.orEmpty(); step = Step.DONE } else { answer = r.shown; kind = ""; step = Step.ANSWER; if (!more) card = null }
    } }
    fun rate(x: String) { scope.launch {
        val c = card?.let { if (x == GOOD) it.copy(answer = answer, ok = true) else it.copy(answer = answer) } ?: Taught(nowIso(), heard, meant, answer, x, kind)
        repo.teach(c); card = c; app.scope.launch { app.sync.sync() }
        if (x == MORE) again(true) else step = Step.DONE
    } }

    when (step) {
        Step.START -> {
            Muted("Mondj egy kérdést. Visszamondom, mit értettem, megmutatom, mit válaszolnék, te pedig értékeled. Ebből tanulom meg a kiejtésedet és azt, milyen válasz hasznos neked.")
            if (!on) { ChipFlow(TRY.map { it to it }, { false }) { heard = it; meant = it; reply() }; TextButton({ heard = ""; meant = ""; step = Step.FIX }) { Text("Inkább beírom") } }
        }
        Step.UNDERSTOOD -> {
            Muted("Ezt értettem:"); Text("„$meant”", style = MaterialTheme.typography.titleLarge); Text("Jól értettem?")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ reply() }, enabled = !on) { Text("Igen") }; OutlinedButton({ step = Step.FIX }, enabled = !on) { Text("Nem") } }
        }
        Step.FIX -> {
            Text(if (heard.isBlank()) "Mit kérdeznél?" else "Mit mondtál valójában?"); TextIn(meant, if (heard.isBlank()) "A kérdésed" else "Javítsd ki, vagy mondd újra", lines = 2) { meant = it }
            Button({ reply() }, enabled = meant.isNotBlank() && !on) { Text(if (heard.isBlank()) "Kérdezem" else "Ezt mondtam") }
        }
        Step.THINK -> { Muted("„$meant”"); LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Gondolkodom…"); Muted("Az első válasz lassabb, amíg a modell betöltődik a PC-n.") }
        Step.ANSWER -> {
            Muted("„$meant”"); Text(answer, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge); Text("Hasznos volt?", style = MaterialTheme.typography.titleMedium)
            BigButton("Hasznos", icon = Icons.Rounded.Check) { rate(GOOD) }
            FilledTonalButton({ rate(MORE) }, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Text(" Hasznos, de több kellene") }
            OutlinedButton({ rate(BAD) }, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Close, null, Modifier.size(18.dp)); Text(" Nem hasznos") }
        }
        Step.DONE -> {
            Text("Megjegyeztem.", style = MaterialTheme.typography.titleMedium)
            if (card?.rate == BAD) OutlinedButton({ again(false) }) { Text("Kérek másik választ") }
            if (!on) TextButton({ step = Step.START; error = "" }) { Text("Vissza a kérdésekhez") }
        }
    }
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.tertiary)
    // ha a mostani felismerő nem megy, a másik még segíthet
    if (other && !p.earLocal) LocalEar()
    if (other && p.earLocal) TextButton({ app.settings.update { it.copy(earLocal = false) }; other = false }) { Text("Vissza a telefon felismerőjére") }
    if (step == Step.START || step == Step.FIX || step == Step.DONE || step == Step.UNDERSTOOD) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        FilledIconButton({ if (!on && step == Step.DONE) step = Step.START; mic() }, Modifier.size(72.dp), colors = if (on) IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary) else IconButtonDefaults.filledIconButtonColors()) { Icon(if (on) Icons.Rounded.Stop else Icons.Rounded.Mic, if (on) "Kész, ennyi" else "Mondom", Modifier.size(34.dp)) }
        if (on) Listening(live) else Muted(if (step == Step.START) "Koppints, és beszélj" else if (step == Step.DONE) "Következő kérdés" else "Újramondom")
    }
}

/** Amit eddig tanult; bármelyik törölhető. */
@Composable
fun TaughtTile() {
    val app = app(); val repo = app.repo; val scope = rememberCoroutineScope(); var all by remember { mutableStateOf(false) }
    val xs by remember { repo.dao.overrides().map { repo.taught() } }.collectAsState(emptyList())
    if (xs.isEmpty()) return
    Tile(title = "Eddig ezt tanultam") {
        Muted("${xs.count { it.second.rate == GOOD }} hasznos, ${xs.count { it.second.rate == MORE }} bővebben, ${xs.count { it.second.rate == BAD }} nem hasznos")
        (if (all) xs else xs.take(5)).forEach { (id, c) ->
            ListRow(c.meant, (when (c.rate) { GOOD -> "Hasznos"; MORE -> "Bővebben kéred"; else -> "Nem volt hasznos" }) + if (c.heard != c.meant) " · így hallottam: „${c.heard}”" else "", trailing = { IconButton({ scope.launch { repo.forget(id); app.sync.sync() } }) { Icon(Icons.Rounded.Close, "Elfelejtem: ${c.meant}") } })
        }
        if (xs.size > 5) TextButton({ all = !all }) { Text(if (all) "Kevesebb" else "Mind a ${xs.size}") }
    }
}
