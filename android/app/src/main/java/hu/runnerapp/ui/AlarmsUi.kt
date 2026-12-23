package hu.runnerapp.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val DAY = listOf("H", "K", "Sze", "Cs", "P", "Szo", "V")
internal fun clockText(min: Int) = "%02d:%02d".format(min / 60, min % 60)
internal fun daysText(d: List<Int>) = when { d.size == 7 -> "minden nap"; d.sorted() == (1..5).toList() -> "hétköznap"; d.sorted() == listOf(6, 7) -> "hétvégén"; else -> d.sorted().joinToString(", ") { DAY[it - 1] } }
private fun openNotifySettings(ctx: Context) = ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))

/** Emlékeztetők, kérdések és a jelzés módja. Alapból csak az óra rezeg. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemindTile() {
    val app = app(); val repo = app.repo; val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    val p by app.settings.flow.collectAsStateWithLifecycle(); val alarms = remember(p.alarms) { Alarms.of(p) }
    var can by remember { mutableStateOf(Alarms.canNotify(ctx)) }; LifecycleResumeEffect(Unit) { can = Alarms.canNotify(ctx); onPauseOrDispose { } }
    var edit by remember { mutableStateOf<Alarm?>(null) }; var pick by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> can = ok; if (!ok) openNotifySettings(ctx) }
    val sets by repo.dao.overrides().collectAsStateWithLifecycle(emptyList()); val freq by produceState("month", sets) { value = repo.setting("s:plan_freq") as? String ?: "month" }
    fun put(f: (Prefs) -> Prefs) { app.settings.update(f); app.remind() }
    val n = alarms.count { it.on && !it.done }
    val note = if (!can) "Nincs engedélyezve" else (if (n == 0) "Nincs emlékeztető" else "$n emlékeztető") + when (p.alarmMode) { "sound" -> " · hanggal"; "phone" -> " · a telefon is rezeg"; else -> " · csak az óra rezeg" }
    FoldTile("remind", "Értesítések", note) {
        if (!can) {
            Text("A telefon most nem engedi, hogy az app értesítsen.")
            BigButton("Értesítések engedélyezése") { if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else openNotifySettings(ctx) }
        }
        Text("Emlékeztetők", style = MaterialTheme.typography.titleSmall)
        alarms.filter { it.once }.sortedBy { it.date + clockText(it.at) }.forEach { a -> OnceRow(a) }
        alarms.filter { !it.once }.forEach { a -> ListRow(a.text, "${clockText(a.at)} · ${daysText(a.days)}${if (a.ring) " · csengő" else ""}", trailing = { Switch(a.on, { v -> Alarms.save(app.settings, a.copy(on = v)); app.remind() }) }) { edit = a } }
        TextButton({ edit = Alarm(java.util.UUID.randomUUID().toString().take(8), "own", "", 12 * 60) }) { Icon(Icons.Rounded.Add, null); Text(" Saját emlékeztető") }
        Text("Hogyan jelezzen?", style = MaterialTheme.typography.titleSmall)
        ChipFlow(listOf("watch" to "Csak az óra rezeg", "phone" to "A telefon is rezeg", "sound" to "Hanggal"), { p.alarmMode == it }) { v -> put { it.copy(alarmMode = v) } }
        SwitchRow("Erősebb jelzés", "Az emlékeztető háromszor egymás után jelez", p.alarmStrong) { v -> put { it.copy(alarmStrong = v) } }
        val trial by Alarms.trial.collectAsStateWithLifecycle(); var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(trial) { while (trial > 0) { now = System.currentTimeMillis(); delay(500) } }
        val left = (trial - now + 999) / 1000; val busy = trial > 0 && left > -60
        fun start() { if (Alarms.test(ctx)) { now = System.currentTimeMillis(); snack("Zárd le a telefont, és figyeld az órát.") } }
        BigButton(if (!busy) "Próba 10 másodperc múlva" else if (left > 0) "Jelzés $left másodperc múlva" else "Most jelez…", icon = Icons.Rounded.Watch, enabled = can && !busy, tonal = true) { start() }
        remember(trial, p) { Alarms.muted(ctx) }?.let { Text(it, color = MaterialTheme.colorScheme.tertiary) }
        if (trial == Alarms.ASK) TrialSheet({ Alarms.trial.value = 0 }, { put { it.copy(alarmMode = "phone") }; Alarms.trial.value = 0; start() }, { Alarms.trial.value = 0; start() }, p.alarmMode == "watch")
        HorizontalDivider()
        Text("Kérdések", style = MaterialTheme.typography.titleSmall)
        SwitchRow("„Ma futsz?”", "Naponta egyszer, időjárással és öltözési tanáccsal", p.notifyRun) { v -> put { it.copy(notifyRun = v) } }
        SwitchRow("Kérdések a tervről", "Kimaradt edzés, hosszabb szünet, ünnep, új időszak", p.notifyAsk) { v -> put { it.copy(notifyAsk = v) } }
        SwitchRow("Vasárnapi összegzés", "Vasárnap este hatkor", p.notifyWeek) { v -> put { it.copy(notifyWeek = v) } }
        OutlinedButton({ pick = true }) { Text("A napi kérdés ideje: ${clockText(p.notifyAt)}") }
        Text("Marad az előző terv, vagy változtatsz? Ezt kérdezzem:", style = MaterialTheme.typography.titleSmall)
        ChipFlow(listOf("month" to "Havonta", "week" to "Hetente", "off" to "Soha"), { freq == it }) { v -> scope.launch { repo.setSetting("s:plan_freq", v) } }
    }
    if (pick) {
        val st = rememberTimePickerState(p.notifyAt / 60, p.notifyAt % 60, true)
        AlertDialog({ pick = false }, { TextButton({ put { it.copy(notifyAt = st.hour * 60 + st.minute) }; pick = false }) { Text("Kész") } }, dismissButton = { TextButton({ pick = false }) { Text("Mégse") } }, text = { TimeInput(st) })
    }
    edit?.let { a -> AlarmSheet(a, alarms.any { it.id == a.id }) { edit = null } }
}

/** A próba után megkérdezi, mi történt az órán, és a válasz szerint mondja meg a teendőt. */
@Composable
private fun TrialSheet(onDone: () -> Unit, stronger: () -> Unit, again: () -> Unit, canStronger: Boolean) = Sheet(onDone) {
    val ctx = LocalContext.current; val snack = LocalSnack.current; var seen by remember { mutableStateOf<Boolean?>(null) }
    if (seen == null) {
        Text("Mi történt az órán?", style = MaterialTheme.typography.titleLarge)
        BigButton("Rezgett") { onDone(); snack("Szuper, az emlékeztetők is így fognak jelezni.") }
        BigButton("Megjelent, de nem rezgett", tonal = true) { seen = true }
        BigButton("Nem jelent meg rajta", tonal = true) { seen = false }
    } else {
        Text(if (seen == true) "Megjelent, de nem rezgett" else "Nem jelent meg az órán", style = MaterialTheme.typography.titleLarge)
        val steps = listOfNotNull(
            Alarms.muted(ctx),
            if (seen == true) "Galaxy Wearable → Az óra beállításai → Rezgés: legyen bekapcsolva az értesítések rezgése, és ne a leggyengébb legyen." else "Galaxy Wearable → Az óra beállításai → Értesítések → Alkalmazásértesítések: kapcsold be a RunnerAPP-ot.",
            "Az órán húzd le a felső sávot: a Ne zavarjanak és az Alvás mód legyen kikapcsolva.",
            "A próba alatt legyen lezárva a telefon, és legyen a csuklódon az óra.",
        )
        steps.forEachIndexed { i, s -> Text("${i + 1}. $s") }
        ctx.packageManager.getLaunchIntentForPackage("com.samsung.android.app.watchmanager")?.let { w -> BigButton("Galaxy Wearable megnyitása", tonal = true) { ctx.startActivity(w) } }
        BigButton("Új próba") { again() }
        if (seen == true && canStronger) { Muted("Ha így sem rezeg, jelezzen a telefon is egy rövidet: lehet, hogy az óra ezt már átveszi."); OutlinedButton(stronger) { Text("Próba telefonrezgéssel") } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlarmSheet(a: Alarm, exists: Boolean, onDone: () -> Unit) = Sheet(onDone) {
    val app = app(); var text by remember { mutableStateOf(a.text) }; var days by remember { mutableStateOf(a.days.toSet()) }; val st = rememberTimePickerState(a.at / 60, a.at % 60, true)
    Text(if (a.kind != "own") a.text else if (exists) "Emlékeztető" else "Új emlékeztető", style = MaterialTheme.typography.titleLarge)
    when (a.kind) {
        "own" -> TextIn(text, "Mire emlékeztesselek?") { text = it }
        "plan" -> Muted("Csak akkor szól, ha aznapra edzés vagy futás van a tervben, és még nincs meg.")
        "food" -> Muted("Csak akkor szól, ha valamelyik étkezés még nincs naplózva.")
        "weight" -> Muted("Csak akkor szól, ha aznap még nem írtad be a súlyod.")
    }
    TimeInput(st, Modifier.align(Alignment.CenterHorizontally))
    ChipFlow((1..7).map { it to DAY[it - 1] }, { it in days }) { d -> days = if (d in days) days - d else days + d }
    BigButton("Mentés", enabled = days.isNotEmpty() && text.isNotBlank()) { Alarms.save(app.settings, a.copy(text = text.trim(), at = st.hour * 60 + st.minute, days = days.sorted(), on = true)); app.remind(); onDone() }
    if (exists && a.kind == "own") TextButton({ Alarms.remove(app.settings, a.id); app.remind(); onDone() }) { Text("Törlés", color = MaterialTheme.colorScheme.error) }
}
