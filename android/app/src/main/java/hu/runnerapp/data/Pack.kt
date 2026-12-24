package hu.runnerapp.data

import android.content.Context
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

/** Egyszer letöltendő beszédmodell (tar.bz2). Rögzített ujjlenyomattal; utána internet nélkül, a telefonon fut. */
class Pack(private val name: String, var url: String, var sha: String, val mb: Int, /** Szabad hely, amennyi a letöltéshez és kibontáshoz kell. */ private val spaceMb: Int, private val files: List<String>) {
    /** Letöltés: null, ha épp nem tölt; különben százalék. */ val progress = MutableStateFlow<Int?>(null)
    val ready = MutableStateFlow(false)
    private val busy = Mutex()

    private fun dir(ctx: Context) = File(ctx.filesDir, name)
    fun file(ctx: Context, n: String) = File(dir(ctx), n)
    fun check(ctx: Context) = files.all { file(ctx, it).isFile }.also { ready.value = it }
    fun delete(ctx: Context) { dir(ctx).deleteRecursively(); check(ctx) }

    /** null, ha sikerült; különben érthető hibaüzenet. */
    suspend fun download(ctx: Context): String? = withContext(Dispatchers.IO) {
        if (check(ctx)) return@withContext null
        if (!busy.tryLock()) return@withContext "Már tölt."
        val pack = File(ctx.cacheDir, "$name.tar.bz2"); val tmp = File(ctx.filesDir, "$name.tmp")
        try {
            progress.value = 0; tmp.deleteRecursively(); tmp.mkdirs()
            if (ctx.filesDir.usableSpace < spaceMb * 1_000_000L) return@withContext "Kevés a szabad hely a telefonon (kb. $spaceMb MB kell)."
            val sum = MessageDigest.getInstance("SHA-256")
            HTTP.newCall(Request.Builder().url(url).header("User-Agent", "RunnerAPP").build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                val all = r.body!!.contentLength(); var n = 0L; val buf = ByteArray(1 shl 16)
                pack.outputStream().use { o -> r.body!!.byteStream().use { i -> while (true) {
                    ensureActive(); val k = i.read(buf); if (k < 0) break
                    o.write(buf, 0, k); sum.update(buf, 0, k); n += k; if (all > 0) progress.value = (n * 95 / all).toInt()
                } } }
            }
            // csak az ellenőrzött csomagot bontjuk ki
            if (sum.digest().joinToString("") { "%02x".format(it) } != sha) return@withContext "A letöltött csomag sérült, próbáld újra."
            pack.inputStream().buffered().use { unpack(it, tmp) }
            if (files.any { !File(tmp, it).isFile }) return@withContext "A letöltött csomag hiányos."
            dir(ctx).deleteRecursively(); if (!tmp.renameTo(dir(ctx))) return@withContext "Nem sikerült elmenteni."
            check(ctx); null
        } catch (e: CancellationException) { throw e } catch (_: Exception) { "Most nem sikerült letölteni. Ellenőrizd az internetet." } finally { pack.delete(); tmp.deleteRecursively(); progress.value = null; busy.unlock() }
    }

    /** Csak a szükséges fájlokat veszi ki, név szerint: a csomag nem írhat máshová. */
    private fun unpack(i: InputStream, to: File) = DataInputStream(BZip2CompressorInputStream(i).buffered(1 shl 16)).use { t ->
        val head = ByteArray(512); val buf = ByteArray(1 shl 16)
        while (true) {
            t.readFully(head); if (head[0] == 0.toByte()) break // üres fejléc: a tar vége
            val n = String(head, 0, 100, Charsets.ISO_8859_1).substringBefore('\u0000').substringAfterLast('/')
            val size = String(head, 124, 12, Charsets.ISO_8859_1).trim(' ', '\u0000').toLong(8); val file = head[156].toInt().toChar() in "0\u0000"
            val out = if (file && n in files) File(to, n).outputStream() else null
            var left = size; try { while (left > 0) { val k = t.read(buf, 0, minOf(left, buf.size.toLong()).toInt()); if (k < 0) throw EOFException(); out?.write(buf, 0, k); left -= k } } finally { out?.close() }
            t.readFully(head, 0, ((512 - size % 512) % 512).toInt())
        }
    }

    private companion object { val HTTP: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
}
