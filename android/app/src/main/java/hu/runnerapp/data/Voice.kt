package hu.runnerapp.data

import android.content.Context
import androidx.work.*
import com.k2fsa.sherpa.onnx.*
import hu.runnerapp.core.Say

/** Imre, a magyar hang (Piper, CC0): egyszer letöltődik, utána internet nélkül, a telefonon beszél. Amíg nincs meg, a telefon saját hangja szól. */
object Voice {
    private const val MODEL = "hu_HU-imre-medium.onnx"
    private const val TOKENS = "tokens.txt"
    val pack = Pack("imre", "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hu_HU-imre-medium.tar.bz2", "7be44b928bb26b03e403660894cd8210828dd8a0e9dccc4bade4a1632fc4f8c4", 67, 250, listOf(MODEL, TOKENS))
    val ready get() = pack.ready
    fun check(ctx: Context) = pack.check(ctx)
    suspend fun download(ctx: Context) = pack.download(ctx)

    private var engine: OfflineTts? = null
    private var broken = false

    class Pcm(val data: ShortArray, val rate: Int)

    /** Egy mondat hangja a kiejtéséből ([Say.speak]); null, ha Imre ezen a telefonon nem tud beszélni. */
    @Synchronized fun make(ctx: Context, phonemes: String, speed: Float): Pcm? {
        if (broken || !check(ctx)) return null
        return try {
            val e = engine ?: OfflineTts(null, OfflineTtsConfig(OfflineTtsModelConfig(vits = OfflineTtsVitsModelConfig(model = pack.file(ctx, MODEL).path, tokens = pack.file(ctx, TOKENS).path), numThreads = 2))).also { engine = it }
            val a = e.generateWithConfig("", GenerationConfig(speed = speed, phonemeCodepoints = arrayOf(phonemes.codePoints().toArray())))
            if (a.samples.isEmpty()) null else Pcm(ShortArray(a.samples.size) { (a.samples[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }, a.sampleRate)
        } catch (_: Throwable) { broken = true; null } // hiányzó natív könyvtár vagy sérült hang: a telefon hangja szól
    }

    /** A memória felszabadítása, ha egy ideje nem beszél. */
    @Synchronized fun rest() { runCatching { engine?.release() }; engine = null }
}

/** Wi-Fin magától letölti Imre hangját. */
class VoiceWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork() = if (Voice.download(applicationContext) == null) Result.success() else if (runAttemptCount < 5) Result.retry() else Result.failure()

    companion object {
        fun schedule(ctx: Context) {
            if (!Voice.check(ctx)) WorkManager.getInstance(ctx).enqueueUniqueWork("voice", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<VoiceWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresStorageNotLow(true).build()).build())
        }
    }
}
