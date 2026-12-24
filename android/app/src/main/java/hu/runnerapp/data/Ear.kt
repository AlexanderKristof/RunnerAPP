package hu.runnerapp.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.k2fsa.sherpa.onnx.*
import kotlin.coroutines.resume
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Magyar beszéd szöveggé. Alapból a telefon felismerője dolgozik; ha az nem megy, a letöltött, internet nélküli. Hangot nem tárol. */
object Ear {
    /** text: amit értett (hibánál a félbemaradt szöveg), error: érthető magyarázat, local: segíthet-e az internet nélküli felismerő. */
    class Heard(val text: String, val error: String? = null, val local: Boolean = false)

    /** NVIDIA Parakeet v3 (CC BY 4.0): magyar géphangokon jóval pontosabb és gyorsabb volt, mint a telefonra való Whisper modellek. */
    val pack = Pack("ful", "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2", "a2bc508667e1016024d4a335627c1f3d866a0b9e70a2279fed299b18e756e3d1", 466, 1300, listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"))

    fun allowed(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    fun system(ctx: Context) = SpeechRecognizer.isRecognitionAvailable(ctx)

    /** Teszthez: a mikrofon helyett ez válaszol. */ var fake: (suspend ((String) -> Unit) -> Heard)? = null
    @Volatile private var done: (() -> Unit)? = null

    enum class Phase { OFF, START, LISTEN, READ }
    /** Hol tart: indul a mikrofon, hallgat, vagy már a szöveget írja. */ val phase = MutableStateFlow(Phase.OFF)
    /** A hangerő 0…1 között, hogy látszódjon, hall-e. */ val level = MutableStateFlow(0f)

    /** A beszéd vége: amit eddig hallott, azt értelmezi. */
    fun finish() { done?.invoke() }

    /** Egy kimondott gondolat. part: az élő, részleges szöveg (főszálon). */
    suspend fun hear(ctx: Context, local: Boolean, part: (String) -> Unit = {}): Heard {
        level.value = 0f; phase.value = Phase.START
        fake?.let { f -> phase.value = Phase.LISTEN; return try { f(part) } finally { phase.value = Phase.OFF } }
        return try { if (!allowed(ctx)) Heard("", "A mikrofon nincs engedélyezve.") else if (local && pack.check(ctx)) own(ctx) else if (system(ctx)) phone(ctx, part) else if (pack.check(ctx)) own(ctx) else Heard("", "Ezen a telefonon nincs beszédfelismerő.", true) } finally { done = null; phase.value = Phase.OFF }
    }

    private suspend fun phone(ctx: Context, part: (String) -> Unit): Heard = withContext(Dispatchers.Main) {
        val r = SpeechRecognizer.createSpeechRecognizer(ctx); var last = ""
        try {
            withTimeoutOrNull(60_000) { suspendCancellableCoroutine { c ->
                fun end(h: Heard) { if (c.isActive) c.resume(h) }
                // van telefon, ahol a felismerő szó nélkül nem indul el: ne várjunk rá egy percet
                val wait = Runnable { if (phase.value == Phase.START) end(Heard("", "A telefon beszédfelismerője nem indult el.", true)) }
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(wait, 6000)
                fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                r.setRecognitionListener(object : RecognitionListener {
                    override fun onPartialResults(b: Bundle?) { best(b).takeIf { it.isNotBlank() }?.let { last = it; part(it) } }
                    override fun onResults(b: Bundle?) { val t = best(b).ifBlank { last }; end(if (t.isBlank()) Heard("", QUIET) else Heard(t)) }
                    override fun onError(e: Int) = end(failed(e, last))
                    override fun onReadyForSpeech(b: Bundle?) { phase.value = Phase.LISTEN }
                    override fun onBeginningOfSpeech() { phase.value = Phase.LISTEN }
                    override fun onRmsChanged(v: Float) { level.value = ((v + 2) / 12).coerceIn(0f, 1f) }
                    override fun onBufferReceived(b: ByteArray?) = Unit
                    override fun onEndOfSpeech() { phase.value = Phase.READ }
                    override fun onEvent(t: Int, b: Bundle?) = Unit
                })
                done = { ctx.mainExecutor.execute { runCatching { r.stopListening() } } }
                r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hu-HU")
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hu-HU").putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L).putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L))
            } } ?: Heard(last, if (last.isBlank()) QUIET else null)
        } finally { runCatching { r.cancel(); r.destroy() } }
    }

    private const val QUIET = "Nem hallottam semmit. Próbáld újra, közelebb a telefonhoz."

    fun failed(e: Int, last: String) = when (e) {
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER, 11 -> Heard(last, "A beszédfelismerőhöz most internet kellene.", true)
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Heard(last, if (last.isBlank()) QUIET else null)
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> Heard(last, "A mikrofon nincs engedélyezve.")
        12, 13 -> Heard(last, "A telefon beszédfelismerőjéből hiányzik a magyar nyelv.", true)
        SpeechRecognizer.ERROR_AUDIO -> Heard(last, "A mikrofont most más használja.")
        else -> Heard(last, "A beszédfelismerő most nem válaszolt. Próbáld újra.", true)
    }

    const val RATE = 16000
    @SuppressLint("MissingPermission") // a hívó előtte megnézte
    fun mic(): AudioRecord? = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(RATE * 2, AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT))) }
        .getOrNull()?.let { if (it.state == AudioRecord.STATE_INITIALIZED) it else { it.release(); null } }

    /** Egy hangdarab a mikrofonból -1…1 között; null, ha elvették a mikrofont. */
    fun read(m: AudioRecord, buf: ShortArray): FloatArray? { val n = m.read(buf, 0, buf.size); return if (n <= 0) null else FloatArray(n) { buf[it] / 32768f } }
    fun loud(x: FloatArray) = sqrt(x.sumOf { it.toDouble() * it } / x.size)

    private suspend fun own(ctx: Context): Heard = withContext(Dispatchers.IO) {
        var stop = false; done = { stop = true }
        val all = ArrayList<FloatArray>(); val m = mic() ?: return@withContext Heard("", "A mikrofont most más használja.")
        try {
            m.startRecording(); phase.value = Phase.LISTEN; val buf = ShortArray(RATE / 10); var floor = 1.0; var spoke = 0; var quiet = 0
            while (currentCoroutineContext().isActive && !stop && all.size < 450) {
                val x = read(m, buf) ?: break; all += x; val l = loud(x); level.value = (l * 6).toFloat().coerceIn(0f, 1f); floor = minOf(floor * 1.02 + 1e-5, l.coerceAtLeast(1e-4))
                if (l > maxOf(floor * 3, 0.006)) { spoke++; quiet = 0 } else quiet++
                if (spoke >= 3 && quiet >= 20 || spoke < 3 && all.size > 80) break
            }
            if (spoke < 3 && !stop) return@withContext Heard("", QUIET)
        } finally { runCatching { m.stop() }; m.release() }
        phase.value = Phase.READ
        val t = runCatching { decode(ctx, all) }.getOrNull() ?: return@withContext Heard("", "Az internet nélküli felismerő ezen a telefonon nem indult el.")
        if (t.isBlank()) Heard("", QUIET) else Heard(t)
    }

    @Synchronized private fun decode(ctx: Context, all: List<FloatArray>): String? = try {
        fun p(n: String) = pack.file(ctx, n).path
        val r = OfflineRecognizer(null, OfflineRecognizerConfig(modelConfig = OfflineModelConfig(transducer = OfflineTransducerModelConfig(p("encoder.int8.onnx"), p("decoder.int8.onnx"), p("joiner.int8.onnx")), tokens = p("tokens.txt"), numThreads = 4, modelType = "nemo_transducer")))
        try { val s = r.createStream(); val x = FloatArray(all.sumOf { it.size }); var at = 0; all.forEach { it.copyInto(x, at); at += it.size }; s.acceptWaveform(x, RATE); r.decode(s); r.getResult(s).text.trim().also { s.release() } } finally { r.release() }
    } catch (_: Throwable) { null }
}
