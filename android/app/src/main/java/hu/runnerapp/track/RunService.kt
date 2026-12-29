package hu.runnerapp.track

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import hu.runnerapp.core.Conf
import hu.runnerapp.core.num
import hu.runnerapp.App
import hu.runnerapp.data.Wake
import hu.runnerapp.MainActivity
import hu.runnerapp.R
import hu.runnerapp.ui.Speech
import hu.runnerapp.core.Fix
import hu.runnerapp.core.clock
import hu.runnerapp.core.num
import hu.runnerapp.core.pace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Előtérben futó rögzítő: lezárt képernyőnél is gyűjti a GPS-pontokat. */
class RunService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val rec get() = (application as App).recorder
    private val fixes = Channel<Fix>(Channel.UNLIMITED)
    private var wake: PowerManager.WakeLock? = null
    private var speech: Speech? = null
    private var started = false

    private val callback = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) {
            for (l in r.locations) fixes.trySend(Fix(l.elapsedRealtimeNanos / 1_000_000, l.latitude, l.longitude, l.accuracy.toDouble(), height(if (l.hasAltitude()) l.altitude else null), LocationCompat.isMock(l)))
        }
    }

    /** A légnyomásmérő a szintkülönbséget méter alatti pontossággal méri, a GPS magassága viszont tízméteres hibákkal ugrál. */
    @Volatile private var air: Double? = null
    private var base: Double? = null
    private val barometer = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) { val h = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, e.values[0]).toDouble(); air = air?.let { it + (h - it) * 0.2 } ?: h }
        override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
    }

    /** Lépések a telefonból: az óra lépései sokszor csak részletekben érkeznek meg. */
    private val walker = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) = rec.step(e.timestamp / 1_000_000, e.values[0].toLong())
        override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
    }

    /** Légnyomásmérővel az első GPS-magassághoz igazított szint; nélküle (vagy amíg nincs mihez igazítani) a GPS magassága. */
    private fun height(gps: Double?): Double? {
        val h = air ?: return gps
        if (base == null && gps != null) base = gps - h
        return base?.let { h + it }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        try {
            ServiceCompat.startForeground(this, 1, notification("Futás rögzítése…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (_: RuntimeException) { // háttérből vagy engedély nélkül nem indulhat; a pontok megvannak, az app megnyitásakor folytatható
            stopSelf()
            return START_NOT_STICKY
        }
        if (started) return START_STICKY
        started = true
        getSystemService(SensorManager::class.java)?.let { m -> m.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let { m.registerListener(barometer, it, SensorManager.SENSOR_DELAY_NORMAL) }
            if (Build.VERSION.SDK_INT < 29 || ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED)
                m.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.let { m.registerListener(walker, it, SensorManager.SENSOR_DELAY_NORMAL, 0) } }
        scope.launch {
            if (i?.action == START) rec.start(SystemClock.elapsedRealtime(), type = i.getStringExtra("type").orEmpty()) else if (!rec.restore(SystemClock.elapsedRealtime())) { stopSelf(); return@launch }
            begin()
            if (i?.action == START) { Wake.start(application as App); speak(if (Wake.on(application as App)) "Indul a mérés, közben hallgatok rád." else "Indul a mérés.") }
            launch { rec.flow.collect { if (it.state == RecState.IDLE) stopSelf() } }
            for (f in fixes) {
                rec.add(f).forEach { speak(it) }
                val t = rec.flow.value
                if (t.state != RecState.IDLE) notify("${num(t.track.distanceM / 1000, 2)} km · ${clock(t.track.activeS)}" + (t.track.avgPace?.let { if (Conf.sport(t.type) == "bike") " · ${num(3600 / it)} km/h" else " · ${pace(it)} /km" } ?: ""))
            }
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission", "WakelockTimeout") // az indító képernyő kéri az engedélyt; a zár a rögzítés végén szabadul fel
    private fun begin() {
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RunnerAPP:futas").apply { acquire() }
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000).setMinUpdateIntervalMillis(1000).setWaitForAccurateLocation(false).build()
        LocationServices.getFusedLocationProviderClient(this).requestLocationUpdates(req, callback, mainLooper)
        speech = Speech(this, AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
    }

    private fun speak(text: String) { if ((application as App).settings.value.voice) speech?.say(text, queue = true) }

    private fun notification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("run", "Futás rögzítése", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra("route", "record"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, "run").setSmallIcon(R.drawable.ic_run).setContentTitle("Futás").setContentText(text).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).build()
    }

    private fun notify(text: String) = getSystemService(NotificationManager::class.java).notify(1, notification(text))

    override fun onDestroy() {
        LocationServices.getFusedLocationProviderClient(this).removeLocationUpdates(callback)
        getSystemService(SensorManager::class.java)?.let { it.unregisterListener(barometer); it.unregisterListener(walker) }
        scope.cancel()
        wake?.takeIf { it.isHeld }?.release()
        speech?.close()
        super.onDestroy()
    }

    companion object {
        private const val START = "start"
        fun start(ctx: Context, type: String = "") { ctx.startForegroundService(Intent(ctx, RunService::class.java).setAction(START).putExtra("type", type)) }
        fun resume(ctx: Context) { ctx.startForegroundService(Intent(ctx, RunService::class.java)) }
    }
}
