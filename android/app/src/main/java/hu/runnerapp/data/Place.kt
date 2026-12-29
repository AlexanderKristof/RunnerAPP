package hu.runnerapp.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import hu.runnerapp.core.RunAnalysis
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Otthon van-e a telefon. Az otthon helye csak ezen a telefonon van meg, nem szinkronizálódik. */
object Place {
    class Spot(val lat: Double, val lon: Double, /** Pontosság méterben. */ val acc: Double)

    private const val NEAR = 200.0 // m: ekkora körön belül otthon vagy
    private const val ROUGH = 500.0 // m: ennél pontatlanabb helyből nem lehet eldönteni

    /** A telefon mostani helye; null, ha nem tudja. */
    var find: suspend (Context) -> Spot? = ::fused

    private fun Context.has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
    fun precise(ctx: Context) = ctx.has(Manifest.permission.ACCESS_FINE_LOCATION)

    /** Bezárt appnál is megnézheti-e a helyet; reggel enélkül nem megy. */
    fun always(ctx: Context) = precise(ctx) && (Build.VERSION.SDK_INT < 29 || ctx.has(Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    @SuppressLint("MissingPermission")
    private suspend fun fused(ctx: Context): Spot? = if (!precise(ctx)) null else withTimeoutOrNull(12_000) {
        suspendCancellableCoroutine { c ->
            runCatching { LocationServices.getFusedLocationProviderClient(ctx).getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null).addOnCompleteListener { t -> if (c.isActive) c.resume(if (t.isSuccessful) t.result else null) } }.onFailure { if (c.isActive) c.resume(null) }
        }
    }?.let { Spot(it.latitude, it.longitude, it.accuracy.toDouble()) }

    /** A mostani hely lesz az otthon; false, ha nincs elég pontos hely. */
    suspend fun setHome(ctx: Context, s: Settings): Boolean {
        val x = find(ctx)?.takeIf { it.acc <= ROUGH } ?: return false
        s.update { it.copy(home = String.format(Locale.ROOT, "%.4f,%.4f", x.lat, x.lon)) }
        return true
    }

    /** Otthon van-e; null, ha nem lehet tudni. */
    suspend fun atHome(ctx: Context, p: Prefs): Boolean? {
        val h = p.home.split(',').mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 2 } ?: return null
        val x = find(ctx)?.takeIf { it.acc <= ROUGH } ?: return null
        return RunAnalysis.haversine(h[0], h[1], x.lat, x.lon) <= NEAR + x.acc
    }
}
