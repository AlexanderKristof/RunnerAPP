package hu.runnerapp.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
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
@Serializable data class SyncResponse(val server_time: String, val changes: Map<String, List<JsonObject>>, val has_more: Boolean = false)
@Serializable data class Health(val status: String)

interface SyncApi {
    @POST("api/sync") suspend fun sync(@Header("Authorization") auth: String, @Body body: SyncRequest): SyncResponse
    @GET("api/health") suspend fun health(@Header("Authorization") auth: String): Health
}

sealed interface SyncResult {
    data class Ok(val sent: Int, val received: Int) : SyncResult
    data object NotConfigured : SyncResult
    /** A PC nem érhető el – ez a mindennapos eset, csendben kihagyjuk. */ data object Offline : SyncResult
    data class Error(val message: String) : SyncResult
}

class SyncClient(private val db: AppDb, private val settings: Settings) {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = true; encodeDefaults = true }
    private val http = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    private fun api(url: String): SyncApi = Retrofit.Builder().baseUrl(normalize(url)).client(http)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType())).build().create(SyncApi::class.java)

    suspend fun sync(): SyncResult = lock.withLock { withContext(Dispatchers.IO) { run() } }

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
                changes.forEach { (t, rows) -> db.markClean(t, rows) }
                res.changes.forEach { (t, rows) -> if (t in SYNC_TABLES) { db.writeRows(t, rows); received += rows.size } }
                sent += batch
                settings.update { it.copy(since = res.server_time) }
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
