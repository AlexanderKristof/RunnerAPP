package hu.runnerapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.data.SyncResult
import hu.runnerapp.data.localDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

fun SyncResult.text() = when (this) {
    is SyncResult.Ok -> if (sent + received == 0) "Minden friss." else "Kész: $sent sor fel, $received sor le."
    SyncResult.NotConfigured -> "Add meg a szervercímet és a tokent."
    SyncResult.Offline -> "A PC most nem érhető el. Ellenőrizd, hogy fut-e a gépen az app, és hogy a Tailscale mindkét eszközön be van-e kapcsolva."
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextIn(url, "Szervercím, pl. 100.64.0.5:5000") { url = it }
        OutlinedTextField(token, { token = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Token") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), shape = MaterialTheme.shapes.small)
        Muted("Mindkettőt a PC-s app Beállítások oldalán találod.")
        BigButton(if (busy) "Szinkronizálás…" else "Szinkronizálás most", icon = Icons.Rounded.Sync, enabled = !busy) {
            busy = true
            scope.launch {
                // másik szerverhez az elejétől kell szinkronizálni
                app.settings.update { it.copy(serverUrl = url.trim(), token = token, since = if (it.serverUrl == url.trim()) it.since else "") }
                val r = app.sync.sync()
                msg = r.text(); busy = false
                if (r is SyncResult.Ok) onSynced()
            }
        }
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
        item { Tile(title = "Megjelenés") { ChipRow(listOf("auto" to "Rendszer szerint", "light" to "Világos", "dark" to "Sötét"), { p.theme == it }) { v -> app.settings.update { it.copy(theme = v) } } } }
        item { UpdateTile() }
        item { Tile(title = "Névjegy") { Muted(DISCLAIMER); Muted("Térképadatok: © OpenStreetMap közreműködői (ODbL). Termékadatok: Open Food Facts (ODbL).") } }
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
