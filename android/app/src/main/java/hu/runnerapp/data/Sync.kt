package hu.runnerapp.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import hu.runnerapp.core.CoreJson
import hu.runnerapp.core.d
import hu.runnerapp.core.obj
import hu.runnerapp.core.str
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import hu.runnerapp.App
import java.io.IOException
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST

@Serializable data class SyncRequest(val since: String, val changes: Map<String, List<JsonObject>>)
@Serializable data class SyncResponse(val server_time: String, val changes: Map<String, List<JsonObject>>, val has_more: Boolean = false, val db: Long = 0, val urls: List<String> = emptyList())
@Serializable data class Health(val status: String)
@Serializable data class AskRequest(val text: String, val more: Boolean = false, val prev: String = "")
@Serializable data class AskResponse(val answer: String, val doubt: Boolean = false)
/** A PC-n futó modell válasza; text null, ha most nem ment, és error mondja meg, miért. */
class Reply(val text: String?, val doubt: Boolean = false, val error: String? = null) { val shown get() = text + if (doubt) " (Ellenőrizd: olyan szám is van benne, amit nem találok az adataidban.)" else "" }

interface SyncApi {
    @POST("api/sync") suspend fun sync(@Header("Authorization") auth: String, @Body body: SyncRequest): SyncResponse
    @POST("api/ask") suspend fun ask(@Header("Authorization") auth: String, @Body body: AskRequest): AskResponse
    @GET("api/health") suspend fun health(@Header("Authorization") auth: String): Health
}

sealed interface SyncResult {
    data class Ok(val sent: Int, val received: Int) : SyncResult
    data object NotConfigured : SyncResult
    /** A PC nem érhető el – ez a mindennapos eset, csendben kihagyjuk. */ data object Offline : SyncResult
    /** A telefonnak sincs hálózata. */ data object NoNetwork : SyncResult
    data class Error(val message: String) : SyncResult
}

const val LAN = "android.permission.ACCESS_LOCAL_NETWORK"

/** Android 17 óta a helyi hálózathoz engedély kell; nélküle a kapcsolat hiba nélkül, időtúllépéssel áll le. */
fun lanAllowed(ctx: Context) = Build.VERSION.SDK_INT < 37 || ctx.checkSelfPermission(LAN) == PackageManager.PERMISSION_GRANTED

/** Van-e egyáltalán hálózat: Tailscale mellett is csak a Wi-Fi vagy a mobilnet számít, mert a VPN internet nélkül is bekapcsolva látszik. */
fun hasNetwork(ctx: Context): Boolean = runCatching {
    val m = ctx.getSystemService(android.net.ConnectivityManager::class.java)
    @Suppress("DEPRECATION") m.allNetworks.mapNotNull { m.getNetworkCapabilities(it) }.any { it.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN) && it.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) }
}.getOrDefault(true)

class SyncClient(private val db: AppDb, private val settings: Settings, private val online: () -> Boolean = { true }) {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = true; encodeDefaults = true }
    private val http = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    private fun api(url: String, client: OkHttpClient = http): SyncApi = Retrofit.Builder().baseUrl(normalize(url)).client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType())).build().create(SyncApi::class.java)

    /** Párosítás a PC QR-kódjával: minden címet egyszerre próbálunk, és a listában legelső működő marad meg. */
    suspend fun pair(urls: List<String>, token: String): SyncResult {
        val tried = tryAll(urls, token)
        val url = tried.firstOrNull { it.second is SyncResult.Ok }?.first ?: return tried.map { it.second }.firstOrNull { it is SyncResult.Error } ?: SyncResult.Offline
        settings.update { it.copy(serverUrl = url, serverUrls = urls.joinToString("\n"), token = token, since = if (it.serverUrl == url) it.since else "") }
        return sync()
    }

    private suspend fun tryAll(urls: List<String>, token: String) = coroutineScope { urls.map { u -> async { u to test(u, token) } }.awaitAll() }

    private val busy = MutableStateFlow(false)
    /** Épp szinkronizál. */ val running: StateFlow<Boolean> = busy

    suspend fun sync(): SyncResult = lock.withLock { withContext(Dispatchers.IO) { try {
        busy.value = true
        var r = run()
        if (r is SyncResult.Offline) {
            // elmentünk otthonról, vagy a gép új címet kapott: a PC többi ismert címét is megpróbáljuk
            val p = settings.value; val rest = p.serverUrls.lines().filter { it.isNotBlank() && normalize(it) != normalize(p.serverUrl) }
            val url = tryAll(rest, p.token).firstOrNull { it.second is SyncResult.Ok }?.first
            if (url != null) { settings.update { it.copy(serverUrl = url) }; r = run() }
        }
        settings.update { it.copy(offline = r is SyncResult.Offline) }
        if (r is SyncResult.Offline && !online()) SyncResult.NoNetwork else r
    } finally { busy.value = false } } }

    private val slow by lazy { http.newBuilder().readTimeout(240, TimeUnit.SECONDS).build() } // a modell betöltése és válasza percekig is tarthat

    /** Kérdés a PC-n futó helyi modellhez. */
    suspend fun ask(text: String, more: Boolean = false, prev: String = ""): Reply = withContext(Dispatchers.IO) {
        if (settings.value.let { it.serverUrl.isBlank() || it.token.isBlank() }) return@withContext Reply(null, error = "Szabad kérdésre a PC-n futó modell válaszol. Előbb párosítsd a telefont a PC-vel a Beállításokban.")
        suspend fun go() = settings.value.let { p -> api(p.serverUrl, slow).ask("Bearer ${p.token}", AskRequest(text.take(600), more, prev.take(4000))) }.let { Reply(it.answer, it.doubt) }
        try {
            try { go() } catch (e: java.net.ConnectException) { if (sync() !is SyncResult.Ok) throw e; go() } catch (e: java.net.SocketTimeoutException) { if (e.message?.contains("connect", true) != true || sync() !is SyncResult.Ok) throw e; go() }
        } catch (e: HttpException) {
            Reply(null, error = when (e.code()) { 503 -> runCatching { json.decodeFromString<Map<String, String>>(e.response()!!.errorBody()!!.string())["error"] }.getOrNull() ?: "A modell most nem elérhető a PC-n."; 404, 405 -> "Ehhez a PC-n is a legújabb RunnerAPP kell."; 401 -> "A token nem egyezik a PC-n lévővel."; else -> "A PC hibát jelzett (${e.code()})." })
        } catch (_: java.net.SocketTimeoutException) { Reply(null, error = "A PC nem válaszolt időben. Lehet, hogy alszik, vagy a modell túl nagy neki.") } catch (_: IOException) { Reply(null, error = "A PC most nem érhető el, ezért erre nem tudok válaszolni.") } catch (_: IllegalArgumentException) { Reply(null, error = "A PC válasza hibás volt. Próbáld újra.") }
    }

    /** Az app megnyitásakor: ha rég volt, magától szinkronizál. */
    suspend fun syncIfOld(minutes: Long = 2) {
        val p = settings.value
        if (p.lastSync.isEmpty() || p.offline || Duration.between(hu.runnerapp.core.parseInstant(p.lastSync), java.time.Instant.now()).toMinutes() >= minutes) sync()
    }

    private suspend fun run(): SyncResult {
        val p = settings.value
        if (p.serverUrl.isBlank() || p.token.isBlank()) return SyncResult.NotConfigured
        val r = attempt {
            val api = api(p.serverUrl)
            var sent = 0
            var received = 0
            do {
                var batch = 0
                val changes = linkedMapOf<String, List<JsonObject>>()
                for (t in SYNC_TABLES) {
                    if (batch >= PAGE) break
                    // a run_points sorai nagyok, abból kevesebb megy egy kérésben
                    val rows = db.dirtyRows(t, if (t == "run_points") minOf(20, PAGE - batch) else PAGE - batch)
                    if (rows.isNotEmpty()) { changes[t] = rows; batch += rows.size }
                }
                val res = api.sync("Bearer ${p.token}", SyncRequest(settings.value.since, changes))
                val known = settings.value.dbSerial
                if (res.db != 0L && res.db != known) {
                    settings.update { it.copy(dbSerial = res.db) }
                    if (known != 0L) { db.markAllDirty(); settings.update { it.copy(since = "") }; batch = 1; continue }
                }
                changes.forEach { (t, rows) -> db.markClean(t, rows) }
                res.changes.forEach { (t, rows) -> if (t in SYNC_TABLES) { db.writeRows(t, rows); received += rows.size } }
                sent += batch
                settings.update { it.copy(since = res.server_time, serverUrls = if (res.urls.isEmpty()) it.serverUrls else res.urls.joinToString("\n")) }
            } while (batch > 0 || res.has_more)
            SyncResult.Ok(sent, received)
        }
        settings.update { if (r is SyncResult.Ok) it.copy(lastSync = nowIso(), lastSyncError = "") else if (r is SyncResult.Error) it.copy(lastSyncError = r.message) else it }
        return r
    }

    suspend fun test(url: String, token: String): SyncResult = withContext(Dispatchers.IO) { attempt { api(url).health("Bearer $token"); SyncResult.Ok(0, 0) } }

    private suspend fun attempt(block: suspend () -> SyncResult): SyncResult = try {
        block()
    } catch (e: HttpException) {
        SyncResult.Error(if (e.code() == 401) "A token nem egyezik a PC-n lévővel." else "A szerver hibát jelzett (${e.code()}).")
    } catch (_: IOException) {
        SyncResult.Offline
    } catch (e: IllegalArgumentException) {
        SyncResult.Error("Hibás szervercím vagy válasz: ${e.message}")
    }

    companion object {
        const val PAGE = 500
        fun normalize(url: String): String {
            val u = url.trim().trimEnd('/')
            return (if ("://" in u) u else "http://$u") + "/"
        }
    }
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        (applicationContext as App).sync.sync()
        return Result.success() // ha a PC nem elérhető, a következő 30 perces körben újra próbáljuk
    }

    companion object {
        fun schedule(ctx: Context) = WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
            "sync", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(Duration.ofMinutes(30)).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build(),
        )
    }
}

/** A PC QR-kódja: címek és token; null, ha a kód nem tőlünk való. */
fun readPairing(text: String): Pair<List<String>, String>? = runCatching {
    val o = CoreJson.parseToJsonElement(text).obj(); val urls = (o["urls"] as List<*>).filterIsInstance<String>().filter { it.startsWith("http://") || it.startsWith("https://") }
    if (o.d("runnerapp") == null || urls.isEmpty() || o.str("token") == null) null else urls to o.str("token")!!
}.getOrNull()
