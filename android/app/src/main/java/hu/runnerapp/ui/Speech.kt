package hu.runnerapp.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import hu.runnerapp.App
import hu.runnerapp.core.Say
import hu.runnerapp.data.Talk
import hu.runnerapp.data.Voice
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Magyar felolvasás Imre hangján; amíg az nincs letöltve, a telefon magyar hangján. Ha az sincs, csendben marad: a szöveg úgyis látszik. */
class Speech(ctx: Context, usage: Int = AudioAttributes.USAGE_ASSISTANT) {
    private val app = ctx.applicationContext
    private val attrs = AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val audio = app.getSystemService(AudioManager::class.java)
    /** Beszéd közben a zene lehalkul. */
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build()
    /** Növekszik, ha a folyamatban lévő beszédnek el kell hallgatnia. */ private val turn = AtomicInteger()
    private val waiting = AtomicInteger()
    private val system = lazy { SystemVoice(app, attrs) }

    /** volume: a telefon hangerejéhez képest, 0–1. queue: megvárja az előzőt. onEnd háttérszálon jön, elhallgattatáskor nem. */
    fun say(text: String, volume: Float = 1f, queue: Boolean = false, speed: Float = (app as? App)?.settings?.value?.let { it.talkSpeed / 100f } ?: 1f, onEnd: (() -> Unit)? = null) {
        if (!queue) stop()
        val my = turn.get(); waiting.incrementAndGet()
        fun end() { if (waiting.decrementAndGet() <= 0) audio.abandonAudioFocusRequest(focus); if (turn.get() == my) onEnd?.invoke() }
        audio.requestAudioFocus(focus)
        WORK.execute {
            val done = Voice.ready.value && runCatching { imre(text, volume, speed, my) }.getOrDefault(false)
            if (done || turn.get() != my) end() else system.value.say(text, volume, speed, queue) { end() }
        }
    }

    /** Mondatonként készül és szól: az első mondat után már nem kell várni. */
    private fun imre(text: String, volume: Float, speed: Float, my: Int): Boolean {
        val all = Say.speak(text); if (all.isEmpty()) return true
        var pcm = Voice.make(app, all[0], speed) ?: return false
        val rate = pcm.rate; val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(min, rate)).build()
        try {
            Talk.headset(app)?.let { t.preferredDevice = it } // fülhallgatóval a hangszóró hallgat
            t.setVolume(volume); t.play()
            var frames = 0
            for (i in all.indices) {
                if (i > 0) pcm = Voice.make(app, all[i], speed) ?: break
                val x = pcm.data + ShortArray((rate * PAUSE / speed).toInt()); var at = 0
                while (at < x.size) { if (turn.get() != my) return true; val n = t.write(x, at, minOf(rate / 5, x.size - at)); if (n <= 0) return true; at += n }
                frames += x.size
            }
            t.stop() // a már beírt hang még végigszól
            val until = System.nanoTime() + 3_000_000_000L
            while (turn.get() == my && t.playbackHeadPosition < frames && System.nanoTime() < until) Thread.sleep(40)
            return true
        } finally { runCatching { t.pause(); t.flush() }; t.release(); REST.schedule({ if (System.nanoTime() - last > IDLE) Voice.rest() }, 61, TimeUnit.SECONDS); last = System.nanoTime() }
    }

    fun stop() { turn.incrementAndGet(); if (system.isInitialized()) system.value.stop() }
    fun close() { stop(); audio.abandonAudioFocusRequest(focus); if (system.isInitialized()) system.value.close() }

    private companion object {
        const val PAUSE = 0.3f // szünet a mondatok között, mp
        const val IDLE = 60_000_000_000L
        @Volatile var last = 0L
        // egy közös szál: ketten egyszerre nem beszélnek
        val WORK = Executors.newSingleThreadExecutor { Thread(it, "beszed").apply { isDaemon = true } }
        val REST = Executors.newSingleThreadScheduledExecutor { Thread(it, "beszed-csend").apply { isDaemon = true } }
    }
}

/** A telefon saját magyar hangja. */
private class SystemVoice(ctx: Context, attrs: AudioAttributes) {
    private var ready = false
    private var failed = false
    private val next = mutableListOf<() -> Unit>()
    private val ends = java.util.concurrent.ConcurrentHashMap<String, () -> Unit>()
    private lateinit var tts: TextToSpeech

    init {
        tts = TextToSpeech(ctx) { st ->
            val go = synchronized(next) {
                ready = st == TextToSpeech.SUCCESS && tts.setLanguage(Locale.forLanguageTag("hu-HU")) >= TextToSpeech.LANG_AVAILABLE; failed = !ready
                next.toList().also { next.clear() }
            }
            if (ready) { tts.setAudioAttributes(attrs); go.forEach { it() } } else finish()
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) = Unit
            override fun onDone(id: String) { ends.remove(id)?.invoke() }
            override fun onStop(id: String, interrupted: Boolean) { ends.remove(id)?.invoke() }
            @Deprecated("régi") override fun onError(id: String) { ends.remove(id)?.invoke() }
        })
    }

    private fun finish() { ends.keys.toList().forEach { ends.remove(it)?.invoke() } }

    fun say(text: String, volume: Float, speed: Float, queue: Boolean, onEnd: () -> Unit) {
        val id = "s" + System.nanoTime(); ends[id] = onEnd
        val go = { tts.setSpeechRate(speed); if (tts.speak(text, if (queue) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH, android.os.Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume) }, id) != TextToSpeech.SUCCESS) ends.remove(id)?.invoke() }
        val now = synchronized(next) { if (!ready && !failed) next += go; ready }
        if (now) go() else if (failed) finish()
    }
    fun stop() { synchronized(next) { next.clear() }; if (ready) tts.stop(); finish() }
    fun close() = tts.shutdown()
}

@Composable
fun rememberSpeech(): Speech {
    val ctx = LocalContext.current; val s = remember { Speech(ctx) }
    DisposableEffect(s) { onDispose { s.close() } }
    return s
}
