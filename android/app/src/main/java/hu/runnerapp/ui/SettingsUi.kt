package hu.runnerapp.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import hu.runnerapp.data.*
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

fun SyncResult.text() = when (this) {
    is SyncResult.Ok -> if (sent + received == 0) "Minden friss." else "Kész: $sent sor fel, $received sor le."
    SyncResult.NotConfigured -> "Add meg a szervercímet és a tokent."
    SyncResult.Offline -> "A PC most nem érhető el. Nézd meg, hogy fut-e a gépen a RunnerAPP, és nem jelez-e tűzfalat a Beállítások oldala. Otthon legyetek ugyanazon a Wi-Fin; máshonnan a Tailscale kell, mindkét eszközön bekapcsolva."
    is SyncResult.Error -> message
}

fun huStamp(iso: String): String = localDateTime(iso).let { "${huDate(it.toLocalDate().toString())} ${it.format(DateTimeFormatter.ofPattern("HH:mm"))}" }

/** Szervercím, token és kézi szinkron; a varázsló és a Beállítások közös része. */
@Composable
fun ServerPart(onSynced: () -> Unit = {}) {
    val app = app(); val scope = rememberCoroutineScope()
    val p by app.settings.flow.collectAsStateWithLifecycle()
    var url by remember { mutableStateOf(p.serverUrl) }
    var token by remember { mutableStateOf(p.token) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    var denied by remember { mutableStateOf(false) }; var next by remember { mutableStateOf<() -> Unit>({}) }
    val lan = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> denied = !ok; if (ok) next() else msg = "Engedély nélkül a telefon nem látja a PC-t. Engedélyezd a „Közeli eszközök” (helyi hálózat) hozzáférést." }
    /** Előbb a helyi hálózat engedélye, csak utána a művelet. */
    fun withLan(go: () -> Unit) { if (lanAllowed(ctx)) { denied = false; go() } else { next = go; lan.launch(LAN) } }
    fun scan() = GmsBarcodeScanning.getClient(ctx, GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()).startScan().addOnSuccessListener { b ->
        val pair = readPairing(b.rawValue.orEmpty())
        if (pair == null) msg = "Ez nem a RunnerAPP kódja. A PC-s appban nyisd meg: Beállítások → QR-kód megjelenítése."
        else { busy = true; msg = "Csatlakozás a PC-hez…"; scope.launch { val r = app.sync.pair(pair.first, pair.second); url = app.settings.value.serverUrl; token = app.settings.value.token; msg = r.text(); busy = false; if (r is SyncResult.Ok) onSynced() } }
    }.addOnFailureListener { msg = "A kódolvasó nem indult el. Az első használathoz internet kell." }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BigButton("QR-kód beolvasása", icon = Icons.Rounded.QrCodeScanner, enabled = !busy) { withLan { scan() } }
        Muted("A PC-s app Beállítások oldalán megjelenő kódot olvasd be: a cím és a token magától kitöltődik. Kézzel is megadhatod:")
        TextIn(url, "Szervercím, pl. 100.64.0.5:5000") { url = it }
        OutlinedTextField(token, { token = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Token") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), shape = MaterialTheme.shapes.small)
        BigButton(if (busy) "Szinkronizálás…" else "Szinkronizálás most", icon = Icons.Rounded.Sync, enabled = !busy, tonal = true) { withLan {
            busy = true
            scope.launch {
                // másik szerverhez az elejétől kell szinkronizálni
                app.settings.update { it.copy(serverUrl = url.trim(), token = token, since = if (it.serverUrl == url.trim()) it.since else "") }
                val r = app.sync.sync()
                msg = r.text(); busy = false
                if (r is SyncResult.Ok) onSynced()
            }
        } }
        if (denied) OutlinedButton({ ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))) }) { Text("Engedélyek megnyitása") }
        msg?.let { Text(it) } ?: if (p.lastSync.isNotEmpty()) Muted("Utoljára: ${huStamp(p.lastSync)}") else Unit
        if (msg == null && p.lastSyncError.isNotEmpty()) Text(p.lastSyncError, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
fun SettingsScreen() {
    val app = app()
    val p by app.settings.flow.collectAsStateWithLifecycle()
    Screen("Beállítások") {
        item { Tile(title = "Szinkronizálás a PC-vel") { ServerPart(); Muted("Magától is fut az app indításakor és 30 percenként, ha elérhető a gép.") } }
        item {
            Tile(title = "Futás") {
                SwitchRow("Hangbemondás", "Minden kilométernél: táv, idő, utolsó km", p.voice) { v -> app.settings.update { it.copy(voice = v) } }
                SwitchRow("Automatikus szünet", "Ha megállsz, például a lámpánál", p.autoPause) { v -> app.settings.update { it.copy(autoPause = v) } }
            }
        }
        item { val nav = LocalNav.current; Tile(title = "Testreszabás", onClick = { nav.navigate("custom") }) { Muted("Futástípusok, étkezések, célok, zónák, távok és a Coach minden határértéke.") } }
        item { LookTile() }
        item { RemindTile() }
        item {
            Tile(title = "Részletes adatok törlése") {
                Text("Ennyi nap után törlődik erről a telefonról az útvonal és a másodperces adat:")
                ChipFlow(listOf(0 to "Soha", 90 to "90 nap", 60 to "60 nap", 30 to "30 nap", 15 to "15 nap", 7 to "7 nap"), { p.keepDays == it }) { v -> app.settings.update { it.copy(keepDays = v, choresOn = "") } }
                Muted("A távok, idők, rekordok, részidők és elemzések mindig megmaradnak. Ha van PC-d, előbb oda felkerül az adat; ott külön állítható.")
            }
        }
        item { UpdateTile() }
        item { Tile(title = "Névjegy") { Muted(DISCLAIMER); Muted("Térképadatok: © OpenStreetMap közreműködői (ODbL). Termékadatok: Open Food Facts (ODbL). Időjárás: Open-Meteo.com (CC BY 4.0).") } }
    }
}

/** Világos vagy sötét, és a színvilág. */
@Composable
fun LookTile() {
    val app = app(); val p by app.settings.flow.collectAsStateWithLifecycle()
    Tile(title = "Megjelenés") {
        ChipFlow(listOf("dark" to "Sötét", "light" to "Világos", "auto" to "Rendszer szerint"), { p.theme == it }) { v -> app.settings.update { it.copy(theme = v) } }
        Text("Színek", style = MaterialTheme.typography.titleSmall)
        PRESETS.forEach { x -> ListRow(x.name, leading = { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { Dot(x.color(true, "strong"), 24.dp); Dot(x.color(true, "strong2"), 24.dp) } }, trailing = { RadioButton(p.scheme == x.code, null) }) { app.settings.update { it.copy(scheme = x.code) } } }
        if (android.os.Build.VERSION.SDK_INT >= 31) ListRow("A telefon háttérképéhez igazodó", trailing = { RadioButton(p.scheme == "system", null) }) { app.settings.update { it.copy(scheme = "system") } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemindTile() {
    val app = app(); val repo = app.repo; val scope = rememberCoroutineScope(); val p by app.settings.flow.collectAsStateWithLifecycle(); var pick by remember { mutableStateOf(false) }
    val sets by repo.dao.overrides().collectAsStateWithLifecycle(emptyList()); val freq by produceState("month", sets) { value = repo.setting("s:plan_freq") as? String ?: "month" }
    Tile(title = "Kérdések és értesítések") {
        SwitchRow("„Ma futsz?”", "Naponta egyszer, időjárással és öltözési tanáccsal", p.notifyRun) { v -> app.settings.update { it.copy(notifyRun = v) } }
        SwitchRow("Kérdések a tervről", "Kimaradt edzés, hosszabb szünet, ünnep, új időszak", p.notifyAsk) { v -> app.settings.update { it.copy(notifyAsk = v) } }
        SwitchRow("Vasárnapi összegzés", "Vasárnap este hatkor", p.notifyWeek) { v -> app.settings.update { it.copy(notifyWeek = v) } }
        OutlinedButton({ pick = true }) { Text("A napi értesítés ideje: %02d:%02d".format(p.notifyAt / 60, p.notifyAt % 60)) }
        Text("Marad az előző terv, vagy változtatsz? Ezt kérdezzem:", style = MaterialTheme.typography.titleSmall)
        ChipFlow(listOf("month" to "Havonta", "week" to "Hetente", "off" to "Soha"), { freq == it }) { v -> scope.launch { repo.setSetting("s:plan_freq", v) } }
    }
    if (pick) {
        val st = rememberTimePickerState(p.notifyAt / 60, p.notifyAt % 60, true)
        AlertDialog({ pick = false }, { TextButton({ app.settings.update { it.copy(notifyAt = st.hour * 60 + st.minute) }; app.remind(); pick = false }) { Text("Kész") } }, dismissButton = { TextButton({ pick = false }) { Text("Mégse") } }, text = { TimeInput(st) })
    }
}

@Composable
fun UpdateTile() {
    val app = app(); val u = app.updater
    val s by u.state.collectAsStateWithLifecycle(); val p by app.settings.flow.collectAsStateWithLifecycle()
    Tile(title = "Verzió és frissítés") {
        Text("RunnerAPP ${hu.runnerapp.BuildConfig.VERSION_NAME}")
        if (!u.enabled) { Muted("Próbaváltozat, nem frissül magától. A kiadott változatot a GitHub Releases oldaláról telepítheted."); return@Tile }
        SwitchRow("Automatikus frissítés", "Wi-Fin letölti, és akkor telepíti, amikor nem használod az appot", p.autoUpdate) { v -> app.settings.update { it.copy(autoUpdate = v) } }
        UpdateButton(s, u)
    }
}

/** Az app hatókörében fut, hogy a képernyő elhagyása ne szakítsa meg a letöltést. */
@Composable
fun UpdateButton(s: hu.runnerapp.data.UpdateState, u: hu.runnerapp.data.Updater) {
    val app = app()
    BigButton(s.busy.ifEmpty { s.found?.let { "Frissítés erre: ${it.version}" } ?: "Frissítés keresése" }, enabled = s.busy.isEmpty(), tonal = s.found == null) { app.scope.launch { if (s.found != null) u.run() else u.find() } }
    if (s.msg.isNotEmpty()) Muted(s.msg)
}
