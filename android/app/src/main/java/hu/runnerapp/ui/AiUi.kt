package hu.runnerapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.runnerapp.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun AiSettings() {
    val app = app(); val p by app.settings.flow.collectAsStateWithLifecycle()
    var key by remember { mutableStateOf(p.aiKey) }; var model by remember { mutableStateOf(p.aiModel) }
    Tile(title = "AI-magyarázat (nem kötelező)") {
        Muted("Saját Claude API-kulccsal a Coach szövegesen is elmagyarázza a jelentéseket, és kérdezhetsz tőle. A használatot az Anthropic a te fiókodon számlázza. Csak összesített mutatók mennek ki (tempó, pulzus, terhelés, súly, étrend), a GPS-útvonal soha.")
        OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text("API-kulcs") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), shape = MaterialTheme.shapes.small)
        TextIn(model, "Modell") { model = it }
        Button({ app.settings.update { it.copy(aiKey = key.trim(), aiModel = model.trim().ifEmpty { Prefs().aiModel }) } }, enabled = key.trim() != p.aiKey || model.trim() != p.aiModel) { Text("Mentés") }
    }
}

private suspend fun safe(f: suspend () -> String): Pair<String?, String?> = try { f() to null } catch (e: CancellationException) { throw e } catch (e: Exception) { null to (e.message ?: "Nem sikerült.") }

/** Egy jelentés szöveges magyarázata; kulcs nélkül nem jelenik meg. */
@Composable
fun AiPart(r: CoachReport) {
    val app = app(); val p by app.settings.flow.collectAsStateWithLifecycle(); val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }; var err by remember { mutableStateOf<String?>(null) }
    if (p.aiKey.isEmpty() && r.ai_text == null) return
    Tile(title = "AI-magyarázat") {
        r.ai_text?.let { Text(it) }; err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (p.aiKey.isNotEmpty()) TextButton({ busy = true; err = null; scope.launch {
            val (t, e) = safe { Ai.ask(p, Ai.report(r), listOf(Turn(true, "Foglald össze ezt a jelentést: mi a legfontosabb tanulság, miért, és mit csináljak legközelebb?"))) }
            if (t != null) app.repo.save(r.copy(ai_text = t)); err = e; busy = false
        } }, enabled = !busy) { Icon(Icons.Rounded.AutoAwesome, null); Text(if (r.ai_text == null) " Magyarázat kérése" else " Új magyarázat") }
    }
}

/** Kérdezz-felelek az összesített mutatókról. */
@Composable
fun AiChat() {
    val app = app(); val p by app.settings.flow.collectAsStateWithLifecycle(); val scope = rememberCoroutineScope()
    if (p.aiKey.isEmpty()) return
    val turns = remember { mutableStateListOf<Turn>() }; var q by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }; var err by remember { mutableStateOf<String?>(null) }
    Tile(title = "Kérdezd a Coachot") {
        turns.forEach { t -> if (t.user) Text(t.text, style = MaterialTheme.typography.titleSmall) else Text(t.text) }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        TextIn(q, "Pl. miért magas a pulzusom könnyű futásnál?", lines = 2) { q = it }
        Button({ val text = q.trim(); busy = true; err = null; scope.launch {
            val (t, e) = safe { val s = app.repo.snapshot(); Ai.ask(p, Ai.overview(s, app.repo.periodReport("MONTH", today())), turns + Turn(true, text)) }
            if (t != null) { turns += Turn(true, text); turns += Turn(false, t); q = "" }
            err = e; busy = false
        } }, enabled = !busy && q.isNotBlank()) { Text("Kérdés küldése") }
    }
}
