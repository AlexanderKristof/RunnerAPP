package hu.runnerapp.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.contracts.ExerciseRouteRequestContract
import hu.runnerapp.core.num
import hu.runnerapp.data.Run
import kotlinx.coroutines.launch

/** Pulzus nélküli futásnál a kézi frissítés. */
@Composable
fun HrPart(r: Run, part: Double) {
    val app = app(); val nav = LocalNav.current; val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }; var msg by remember { mutableStateOf<String?>(null) }
    HorizontalDivider()
    Muted(msg ?: when {
        part < 0.01 -> "A pulzus még nem érkezett meg az óráról."
        part < 0.5 -> "A pulzus eddig csak a futás ${num(part * 100, 0)}%-ához érkezett meg, ezért még nem számolok vele."
        else -> "A pulzus a futás ${num(part * 100, 0)}%-ához megérkezett, a többit még várom."
    } + " Magától is újrapróbálom, két napig. Ha sietnél: nyisd meg a Samsung Healtht, hogy az óra szinkronizáljon, aztán koppints ide.")
    Row {
        FilledTonalButton({
            busy = true
            scope.launch {
                val ok = runCatching { if (!app.health.ready()) null else app.health.match(r) }.getOrDefault(false)
                msg = when (ok) { true -> "Megjött a pulzus."; false -> "Még nincs friss adat. Nyisd meg a Samsung Healtht, hogy az óra szinkronizáljon, aztán próbáld újra."; null -> null }
                busy = false
                if (ok == null) nav.navigate("health")
            }
        }, enabled = !busy) { Icon(Icons.Rounded.Favorite, null); Text(if (busy) " Keresés…" else " Pulzusadatok frissítése") }
    }
}

/** Külön engedélyt kérő útvonal egy importált futáshoz. */
@Composable
fun RoutePart(r: Run) {
    val app = app(); val scope = rememberCoroutineScope(); val snack = LocalSnack.current
    val ask = rememberLauncherForActivityResult(ExerciseRouteRequestContract()) { route -> if (route == null) snack("Ehhez nem érhető el útvonal.") else scope.launch { app.health.attachRoute(r, route) } }
    HorizontalDivider()
    Muted("Az órától útvonal még nem érkezett ehhez.")
    TextButton({ runCatching { ask.launch(r.source_id!!) }.onFailure { snack("A Health Connect nem érhető el.") } }) { Text("Útvonal lekérése") }
}

@Composable
fun HealthScreen() {
    val app = app(); val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val status = remember { app.health.status() }
    var granted by remember { mutableStateOf<Set<String>?>(null) }; var msg by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { granted = app.health.granted() }
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { scope.launch { granted = app.health.granted() } }
    Screen("Az óra adatai") {
        item {
            Tile(title = "Így jut ide az óra adata") {
                Text("Fit3 → Samsung Health → Health Connect → RunnerAPP"); Text("1. A Samsung Healthben: Beállítások → Health Connect, és engedélyezd a szinkronizálást.")
                Text("2. Itt engedélyezd az olvasást."); Text("3. Futáskor és sétánál indíts edzést az órán, mert úgy mér sűrűn pulzust.")
                Muted("A beállítás után óránként és minden megnyitáskor magától átjönnek a futások, a séták, a pulzus, a lépés és az alvás. A RunnerAPP elmenti őket sajátként, és maga elemzi.")
            }
        }
        if (status != "ok") item {
            Tile(color = MaterialTheme.colorScheme.tertiaryContainer) {
                Text(if (status == "update") "A Health Connect hiányzik vagy régi. Telepítsd a Play Áruházból." else "Ezen a telefonon nem érhető el a Health Connect.")
                if (status == "update") Button({ runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, "market://details?id=com.google.android.apps.healthdata".toUri())) } }) { Text("Megnyitás a Play Áruházban") }
            }
        } else item {
            val need = app.health.permissions(); val missing = need - granted.orEmpty()
            Tile(title = "Olvasás") {
                Text(if (granted == null) "Ellenőrzés…" else if (missing.isEmpty()) "Minden engedély megvan." else "${missing.size} engedély hiányzik: pulzus, lépés, edzés, alvás, vagy a háttérben olvasás.")
                if (granted != null && missing.isNotEmpty()) BigButton("Engedélyek megadása") { ask.launch(need) }
                if (!granted.isNullOrEmpty()) BigButton(if (busy) "Olvasás…" else "Frissítés most", icon = Icons.Rounded.Sync, enabled = !busy, tonal = missing.isNotEmpty()) { busy = true; app.scope.launch { msg = app.health.refresh().text; busy = false } }
                msg?.let { Text(it) }
                val sleep by produceState<String?>(null, granted, msg) { value = app.health.sleepState() }
                sleep?.let { Text(sleepRoute(it)) }
                Muted("Amit az app maga rögzített, azt nem vesszük át még egyszer.")
            }
        }
    }
}
