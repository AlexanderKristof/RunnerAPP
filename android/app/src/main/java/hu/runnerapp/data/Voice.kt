package hu.runnerapp.data

import android.content.Context
import androidx.work.*
import com.k2fsa.sherpa.onnx.*
import hu.runnerapp.core.Say
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/** Imre, a magyar hang (Piper, CC0): egyszer letöltődik, utána internet nélkül, a telefonon beszél. Amíg nincs meg, a telefon saját hangja szól. */
object Voice {
    var url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hu_HU-imre-medium.tar.bz2"
    var sha = "7be44b928bb26b03e403660894cd8210828dd8a0e9dccc4bade4a1632fc4f8c4"
    const val MB = 67
    private const val MODEL = "hu_HU-imre-medium.onnx"
    private const val TOKENS = "tokens.txt"

    /** Letöltés: null, ha épp nem tölt; különben százalék. */ val progress = MutableStateFlow<Int?>(null)
    val ready = MutableStateFlow(false)
    private val busy = Mutex()
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    private fun dir(ctx: Context) = File(ctx.filesDir, "imre")
    fun check(ctx: Context) = File(dir(ctx), MODEL).isFile.also { ready.value = it }

    /** null, ha sikerült; különben érthető hibaüzenet. */
    suspend fun download(ctx: Context): String? = withContext(Dispatchers.IO) {
        if (check(ctx)) return@withContext null
        if (!busy.tryLock()) return@withContext "Már tölt."
        val pack = File(ctx.cacheDir, "imre.tar.bz2"); val tmp = File(ctx.filesDir, "imre.tmp")
        try {
            progress.value = 0; tmp.deleteRecursively(); tmp.mkdirs()
            if (ctx.filesDir.usableSpace < 250_000_000) return@withContext "Kevés a szabad hely a telefonon (kb. 250 MB kell)."
            val sum = MessageDigest.getInstance("SHA-256")
            http.newCall(Request.Builder().url(url).header("User-Agent", "RunnerAPP").build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                val all = r.body!!.contentLength(); var n = 0L; val buf = ByteArray(1 shl 16)
                pack.outputStream().use { o -> r.body!!.byteStream().use { i -> while (true) {
                    ensureActive(); val k = i.read(buf); if (k < 0) break
                    o.write(buf, 0, k); sum.update(buf, 0, k); n += k; if (all > 0) progress.value = (n * 95 / all).toInt()
                } } }
            }
            // csak az ellenőrzött csomagot bontjuk ki
            if (sum.digest().joinToString("") { "%02x".format(it) } != sha) return@withContext "A letöltött hang sérült, próbáld újra."
            pack.inputStream().buffered().use { unpack(it, tmp) }
            if (!File(tmp, MODEL).isFile || !File(tmp, TOKENS).isFile) return@withContext "A letöltött hang hiányos."
            dir(ctx).deleteRecursively(); if (!tmp.renameTo(dir(ctx))) return@withContext "Nem sikerült elmenteni a hangot."
            check(ctx); null
        } catch (e: CancellationException) { throw e } catch (_: Exception) { "Most nem sikerült letölteni. Ellenőrizd az internetet." } finally { pack.delete(); tmp.deleteRecursively(); progress.value = null; busy.unlock() }
    }

    /** Csak a két szükséges fájlt veszi ki, név szerint: a csomag nem írhat máshová. */
    private fun unpack(i: InputStream, to: File) = DataInputStream(BZip2CompressorInputStream(i).buffered(1 shl 16)).use { t ->
        val head = ByteArray(512); val buf = ByteArray(1 shl 16)
        while (true) {
            t.readFully(head); if (head[0] == 0.toByte()) break // üres fejléc: a tar vége
            val name = String(head, 0, 100, Charsets.ISO_8859_1).substringBefore('\u0000').substringAfterLast('/')
            val size = String(head, 124, 12, Charsets.ISO_8859_1).trim(' ', '\u0000').toLong(8); val file = head[156].toInt().toChar() in "0\u0000"
            val out = if (file && (name == MODEL || name == TOKENS)) File(to, name).outputStream() else null
            var left = size; try { while (left > 0) { val n = t.read(buf, 0, minOf(left, buf.size.toLong()).toInt()); if (n < 0) throw EOFException(); out?.write(buf, 0, n); left -= n } } finally { out?.close() }
            t.readFully(head, 0, ((512 - size % 512) % 512).toInt())
        }
    }

    private var engine: OfflineTts? = null
    private var broken = false

    class Pcm(val data: ShortArray, val rate: Int)

    /** Egy mondat hangja a kiejtéséből ([Say.speak]); null, ha Imre ezen a telefonon nem tud beszélni. */
    @Synchronized fun make(ctx: Context, phonemes: String, speed: Float): Pcm? {
        if (broken || !check(ctx)) return null
        return try {
            val e = engine ?: dir(ctx).let { d -> OfflineTts(null, OfflineTtsConfig(OfflineTtsModelConfig(vits = OfflineTtsVitsModelConfig(model = File(d, MODEL).path, tokens = File(d, TOKENS).path), numThreads = 2))) }.also { engine = it }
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
