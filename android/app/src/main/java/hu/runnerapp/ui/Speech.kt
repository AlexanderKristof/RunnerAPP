package hu.runnerapp.ui

import android.content.Context
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

/** Magyar felolvasás. Ha nincs magyar hang a telefonon, csendben marad: a szöveg úgyis látszik. */
class Speech(ctx: Context) {
    private var ready = false
    private var next: String? = null
    private lateinit var tts: TextToSpeech

    init {
        tts = TextToSpeech(ctx.applicationContext) { st ->
            if (st == TextToSpeech.SUCCESS && tts.setLanguage(Locale.forLanguageTag("hu-HU")) >= TextToSpeech.LANG_AVAILABLE) { ready = true; next?.let { say(it) }; next = null }
        }
    }

    fun say(text: String) { if (ready) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tanács") else next = text }
    fun close() = tts.shutdown()
}

@Composable
fun rememberSpeech(): Speech {
    val ctx = LocalContext.current; val s = remember { Speech(ctx) }
    DisposableEffect(s) { onDispose { s.close() } }
    return s
}
