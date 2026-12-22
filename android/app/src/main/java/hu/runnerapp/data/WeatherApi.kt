package hu.runnerapp.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import hu.runnerapp.core.*
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Időjárás az Open-Meteóról (ingyenes, kulcs nélkül, CC BY 4.0). Csak egy kb. 10 km-re kerekített hely megy ki. */
object WeatherApi {
    var base = "https://api.open-meteo.com/"
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()
    private const val COLS = "temperature_2m,apparent_temperature,precipitation_probability,precipitation,wind_speed_10m"

    fun url(lat: Double, lon: Double) = String.format(Locale.ROOT, "%sv1/forecast?latitude=%.1f&longitude=%.1f&hourly=%s&past_days=1&forecast_days=2&timeformat=unixtime", base, lat, lon, COLS)

    /** Az adott óra időjárása; internet nélkül null. */
    suspend fun fetch(lat: Double, lon: Double, atS: Double = System.currentTimeMillis() / 1000.0): Weather? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(url(lat, lon)).header("User-Agent", "RunnerAPP").build()).execute().use { r ->
                if (!r.isSuccessful) null else (CoreJson.parseToJsonElement(r.body!!.string()).plain() as Obj).o("hourly")?.let { Life.weatherAt(it, atS) }
            }
        }.getOrNull()
    }

    /** Hol vagyunk: a telefon közelítő helye, különben a legutóbbi útvonalas futás kezdete. */
    @SuppressLint("MissingPermission")
    suspend fun place(ctx: Context, repo: Repo): Pair<Double, Double>? {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            val l = withTimeoutOrNull(4000) {
                suspendCancellableCoroutine { c ->
                    runCatching { LocationServices.getFusedLocationProviderClient(ctx).getCurrentLocation(Priority.PRIORITY_LOW_POWER, null).addOnCompleteListener { t -> if (c.isActive) c.resume(if (t.isSuccessful) t.result else null) } }.onFailure { if (c.isActive) c.resume(null) }
                }
            }
            if (l != null) return l.latitude to l.longitude
        }
        return repo.dao.runs().first().take(10).firstNotNullOfOrNull { repo.points(it.id).firstOrNull()?.let { p -> p.lat to p.lon } }
    }

    /** A futás órájának időjárása a futás mellé, hogy legközelebb össze tudjuk hasonlítani. */
    suspend fun attach(repo: Repo, runId: String) {
        val r = repo.dao.run(runId).first() ?: return
        val start = parseInstant(r.start_time).epochSecond.toDouble()
        if (System.currentTimeMillis() / 1000 - start > 86400 || repo.dao.runInfo(uid("run_info", runId)).first()?.temp_c != null) return
        val p = repo.points(runId).firstOrNull() ?: return
        val w = fetch(p.lat, p.lon, start) ?: return
        repo.editRunInfo(runId) { it.copy(temp_c = w.temp, feels_c = w.feels, wind_kmh = w.wind, rain_pct = w.rainPct) }
    }
}
