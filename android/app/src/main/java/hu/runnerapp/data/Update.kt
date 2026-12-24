package hu.runnerapp.data

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import androidx.work.*
import hu.runnerapp.App
import hu.runnerapp.BuildConfig
import hu.runnerapp.R
import hu.runnerapp.track.RecState
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

data class Release(val version: String, val name: String, val url: String, val size: Long, val sha256: String)
/** found: elérhető új verzió; busy: ami épp folyik; msg: az utolsó művelet eredménye. */
data class UpdateState(val found: Release? = null, val busy: String = "", val msg: String = "")

private const val REPO = "AlexanderKristof/RunnerAPP"

/** Az új APK-t a projekt nyilvános GitHub-kiadásai közül tölti le. Csak a kiadott (állandó kulccsal aláírt) appban működik: másra a rendszer nem engedi ráírni. */
class Updater(private val app: App, private val latest: String = "https://api.github.com/repos/$REPO/releases/latest", private val source: String = "https://github.com/$REPO/releases/download/", val enabled: Boolean = !BuildConfig.DEBUG) {
    val state = MutableStateFlow(UpdateState())
    private val dir get() = File(app.cacheDir, "update").apply { mkdirs() }

    private fun open(url: String, accept: String) = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 20000; readTimeout = 60000; setRequestProperty("User-Agent", "RunnerAPP"); setRequestProperty("Accept", accept) }

    /** Az újabb kiadás, vagy null, ha ez a legfrissebb. Hálózati hibánál IOException. */
    suspend fun check(current: String = BuildConfig.VERSION_NAME): Release? = withContext(Dispatchers.IO) {
        val c = open(latest, "application/vnd.github+json")
        try {
            if (c.responseCode == 404) return@withContext null // még nincs kiadás
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val rel = Json.parseToJsonElement(c.inputStream.bufferedReader().readText()).jsonObject
            fun JsonObject.s(k: String) = (get(k) as? JsonPrimitive)?.contentOrNull.orEmpty()
            val v = rel.s("tag_name").removePrefix("v")
            if (!newer(v, current)) return@withContext null
            rel["assets"]?.jsonArray?.map { it.jsonObject }?.firstOrNull { a -> Regex("RunnerAPP-v?[\\d.]+\\.apk").matches(a.s("name")) && a.s("browser_download_url").startsWith(source, true) && a.s("digest").startsWith("sha256:") }
                ?.let { a -> Release(v, a.s("name"), a.s("browser_download_url"), a.s("size").toLongOrNull() ?: 0, a.s("digest").removePrefix("sha256:")) }
        } finally { c.disconnect() }
    }

    suspend fun download(r: Release, progress: (Int) -> Unit = {}): File = withContext(Dispatchers.IO) {
        val out = File(dir, r.name)
        if (out.exists() && sha(out) == r.sha256) return@withContext out
        dir.listFiles()?.forEach { it.delete() }
        val tmp = File(dir, r.name + ".part"); val c = open(r.url, "application/octet-stream")
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            c.inputStream.use { i -> tmp.outputStream().use { o -> val b = ByteArray(1 shl 16); var n = 0L; while (true) { val k = i.read(b); if (k < 0) break; o.write(b, 0, k); n += k; if (r.size > 0) progress((n * 100 / r.size).toInt().coerceAtMost(100)) } } }
        } finally { c.disconnect() }
        if (sha(tmp) != r.sha256) { tmp.delete(); throw IOException("a letöltött fájl sérült") }
        if (!tmp.renameTo(out)) throw IOException("nem sikerült elmenteni")
        out
    }

    private fun sha(f: File): String { val d = MessageDigest.getInstance("SHA-256"); f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val k = i.read(b); if (k < 0) break; d.update(b, 0, k) } }; return d.digest().joinToString("") { "%02x".format(it) } }

    /** Az első frissítést a rendszer megerősítteti; a továbbiakat Android 12-től kérdés nélkül telepíti. */
    fun install(f: File) {
        val pi = app.packageManager.packageInstaller
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(app.packageName); setSize(f.length()); if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED) }
        val id = pi.createSession(p)
        try {
            pi.openSession(id).use { s ->
                s.openWrite("app", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                s.commit(PendingIntent.getBroadcast(app, id, Intent(app, UpdateReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0).intentSender)
            }
        } catch (e: Exception) { runCatching { pi.abandonSession(id) }; throw e }
    }

    suspend fun find(quiet: Boolean = false) {
        if (!enabled || state.value.busy.isNotEmpty()) return
        state.update { it.copy(busy = "Keresem az új verziót…", msg = "") }
        val r = runCatching { check() }.onFailure { if (it is CancellationException) { state.update { s -> s.copy(busy = "") }; throw it } }
        state.value = UpdateState(r.getOrNull() ?: state.value.found.takeIf { r.isFailure }, "", if (quiet) "" else if (r.isFailure) "Most nem érem el a GitHubot. Próbáld meg később." else if (r.getOrNull() == null) "Ez a legfrissebb verzió." else "")
    }

    suspend fun run() {
        val r = state.value.found ?: return
        if (!enabled || state.value.busy.isNotEmpty()) return
        if (recording()) { state.update { it.copy(msg = "Előbb fejezd be a futás rögzítését: frissítéskor az app újraindul.") }; return }
        try {
            state.update { it.copy(busy = "Letöltés…", msg = "") }
            val f = download(r) { p -> state.update { it.copy(busy = "Letöltés: $p%") } }
            state.update { it.copy(busy = "Telepítés…") }
            withContext(Dispatchers.IO) { install(f) }
        } catch (e: CancellationException) { state.update { it.copy(busy = "") }; throw e
        } catch (e: Exception) { state.update { it.copy(busy = "", msg = "A frissítés nem sikerült: ${e.message ?: "ismeretlen hiba"}.") } }
    }

    /** Rögzítés közben sosem telepítünk, mert az leállítaná. */
    private fun recording() = app.recorder.flow.value.state != RecState.IDLE || app.recorder.interrupted || app.settings.value.belt.isNotEmpty()

    /** Magától edzés közben sem telepítünk. Kézzel lehet: a sorozatok már el vannak mentve. Egy nyitva felejtett edzés hat óra után nem számít. */
    suspend fun busy(): Boolean {
        val from = hu.runnerapp.core.ISO_UTC.format(java.time.Instant.now().minus(java.time.Duration.ofHours(6)))
        return recording() || app.repo.dao.sessions().first().any { it.end_time == null && it.start_time >= from }
    }

    companion object {
        private fun parts(v: String) = Regex("\\d+").findAll(v).map { it.value.toInt() }.toList().dropLastWhile { it == 0 }
        fun newer(a: String, b: String): Boolean { val x = parts(a); val y = parts(b); for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }; return false }
        fun visible() = ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }
}

/** A rendszer telepítőjének válasza: megerősítést kér, vagy hibát jelez. (Siker esetén az app már újraindult.) */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val st = (ctx.applicationContext as App).updater.state
        when (val s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                st.update { it.copy(busy = "") }
                val ask = IntentCompat.getParcelableExtra(i, Intent.EXTRA_INTENT, Intent::class.java)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return
                if (Updater.visible()) ctx.startActivity(ask) else {
                    val nm = ctx.getSystemService(NotificationManager::class.java)
                    nm.createNotificationChannel(NotificationChannel("update", "Frissítés", NotificationManager.IMPORTANCE_DEFAULT))
                    nm.notify(77, NotificationCompat.Builder(ctx, "update").setSmallIcon(R.drawable.ic_run).setContentTitle("Új RunnerAPP-verzió").setContentText("Koppints a telepítéshez.").setAutoCancel(true)
                        .setContentIntent(PendingIntent.getActivity(ctx, 77, ask, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
                }
            }
            PackageInstaller.STATUS_SUCCESS -> st.value = UpdateState()
            else -> st.update { it.copy(busy = "", msg = when (s) {
                PackageInstaller.STATUS_FAILURE_ABORTED -> "A telepítést megszakítottad."
                PackageInstaller.STATUS_FAILURE_BLOCKED -> "A telefon letiltotta a telepítést."
                PackageInstaller.STATUS_FAILURE_STORAGE -> "Nincs elég hely a telefonon."
                PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Az új verzió nem telepíthető erre a változatra."
                else -> "A telepítés nem sikerült."
            }) }
        }
    }
}

/** Naponta kétszer, Wi-Fin: megkeresi, letölti és telepíti az új verziót, ha az app épp nincs használatban. */
class UpdateWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App; val u = app.updater
        if (!app.settings.value.autoUpdate) return Result.success()
        u.find(true)
        if (u.state.value.found != null && !Updater.visible() && !u.busy()) u.run()
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) = WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("update", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<UpdateWorker>(Duration.ofHours(12))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build()).build())
    }
}
