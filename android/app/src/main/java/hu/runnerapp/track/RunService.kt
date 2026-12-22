package hu.runnerapp.track

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import hu.runnerapp.App
import hu.runnerapp.MainActivity
import hu.runnerapp.R
import hu.runnerapp.core.Fix
import hu.runnerapp.core.clock
import hu.runnerapp.core.num
import hu.runnerapp.core.pace
import java.util.Locale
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
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var started = false
    private lateinit var focus: AudioFocusRequest

    private val callback = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) {
            for (l in r.locations) fixes.trySend(Fix(l.elapsedRealtimeNanos / 1_000_000, l.latitude, l.longitude, l.accuracy.toDouble(), if (l.hasAltitude()) l.altitude else null))
        }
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
        scope.launch {
            if (i?.action == START) rec.start(SystemClock.elapsedRealtime()) else if (!rec.restore(SystemClock.elapsedRealtime())) { stopSelf(); return@launch }
            begin()
            launch { rec.flow.collect { if (it.state == RecState.IDLE) stopSelf() } }
            for (f in fixes) {
                rec.add(f).forEach { speak(it) }
                val t = rec.flow.value
                if (t.state != RecState.IDLE) notify("${num(t.track.distanceM / 1000, 2)} km · ${clock(t.track.activeS)}" + (t.track.avgPace?.let { " · ${pace(it)} /km" } ?: ""))
            }
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission", "WakelockTimeout") // az indító képernyő kéri az engedélyt; a zár a rögzítés végén szabadul fel
    private fun begin() {
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RunnerAPP:futas").apply { acquire() }
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000).setMinUpdateIntervalMillis(1000).setWaitForAccurateLocation(false).build()
        LocationServices.getFusedLocationProviderClient(this).requestLocationUpdates(req, callback, mainLooper)
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build()
        tts = TextToSpeech(this) { st ->
            if (st == TextToSpeech.SUCCESS) {
                val t = tts ?: return@TextToSpeech
                ttsReady = t.setLanguage(Locale.forLanguageTag("hu-HU")) >= TextToSpeech.LANG_AVAILABLE
                t.setAudioAttributes(attrs)
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(focus) }
                    @Deprecated("Deprecated in Java") override fun onError(id: String?) = onDone(id)
                })
            }
        }
    }

    private fun speak(text: String) {
        if (!(application as App).settings.value.voice || !ttsReady) return
        getSystemService(AudioManager::class.java).requestAudioFocus(focus)
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, text)
    }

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
        scope.cancel()
        wake?.takeIf { it.isHeld }?.release()
        tts?.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val START = "start"
        fun start(ctx: Context) { ctx.startForegroundService(Intent(ctx, RunService::class.java).setAction(START)) }
        fun resume(ctx: Context) { ctx.startForegroundService(Intent(ctx, RunService::class.java)) }
    }
}
