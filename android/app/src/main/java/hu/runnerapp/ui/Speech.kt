package hu.runnerapp.ui

import android.content.Context
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

/** Magyar felolvasás. Ha nincs magyar hang a telefonon, csendben marad: a szöveg úgyis látszik. */
class Speech(ctx: Context) {
    private var ready = false
    private var next: (() -> Unit)? = null
    private val ends = java.util.concurrent.ConcurrentHashMap<String, () -> Unit>()
    private lateinit var tts: TextToSpeech

    init {
        tts = TextToSpeech(ctx.applicationContext) { st ->
            if (st == TextToSpeech.SUCCESS && tts.setLanguage(Locale.forLanguageTag("hu-HU")) >= TextToSpeech.LANG_AVAILABLE) { ready = true; next?.invoke(); next = null } else { ends.values.forEach { it() }; ends.clear() }
        }
        tts.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(id: String) = Unit
            override fun onDone(id: String) { ends.remove(id)?.invoke() }
            @Deprecated("régi") override fun onError(id: String) { ends.remove(id)?.invoke() }
        })
    }

    /** volume: a telefon hangerejéhez képest, 0–1. onEnd háttérszálon jön. */
    fun say(text: String, volume: Float = 1f, onEnd: (() -> Unit)? = null) {
        val id = "s" + System.nanoTime(); onEnd?.let { ends[id] = it }
        val go = { tts.speak(text, TextToSpeech.QUEUE_FLUSH, android.os.Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume) }, id); Unit }
        if (ready) go() else next = go
    }
    fun stop() { next = null; ends.clear(); if (ready) tts.stop() }
    fun close() = tts.shutdown()
}

@Composable
fun rememberSpeech(): Speech {
    val ctx = LocalContext.current; val s = remember { Speech(ctx) }
    DisposableEffect(s) { onDispose { s.close() } }
    return s
}
