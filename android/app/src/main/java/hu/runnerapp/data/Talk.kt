package hu.runnerapp.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import hu.runnerapp.App
import hu.runnerapp.R
import hu.runnerapp.ui.Speech
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Mikor szólalhat meg az app: fülhallgatón igen, hangszórón csak ha megengedték. A szöveg mindig látszik is. */
object Talk {
    private val HEAD = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_BLE_HEADSET)

    /** A csatlakozó fülhallgató vagy fejhallgató; zenéhez való, nem hívásos kimenet, ha van ilyen. */
    fun headset(ctx: Context): AudioDeviceInfo? = ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type in HEAD }.minByOrNull { if (it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) 1 else 0 }
    fun head(ctx: Context) = headset(ctx) != null

    fun may(ctx: Context, p: Prefs) = if (head(ctx)) p.talkHead else p.talkLoud == "yes" && ctx.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_NORMAL

    /** Emlékeztető felolvasása a háttérből. */
    fun remind(app: App, text: String) { if (may(app, app.settings.value)) TalkService.start(app, "Emlékeztető. $text") }
}

/** Beszéd a háttérből, az app megnyitása nélkül. A rendszer csak így, látható értesítéssel engedi. */
class TalkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var speech: Speech? = null
    private var job: Job? = null

    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        val app = application as App; val before = job; val text = i?.getStringExtra("text")
        try { ServiceCompat.startForeground(this, NOTE, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) } catch (_: RuntimeException) { // a rendszer most nem engedi: legalább az értesítés jöjjön
            if (text == null) app.scope.launch { Morning.greet(app) }
            stopSelf(id); return START_NOT_STICKY
        }
        job = scope.launch {
            before?.join()
            val wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RunnerAPP:beszed").apply { acquire(180_000) }
            try {
                val t = text ?: Morning.greet(app)
                // az ébresztő hangsávja: a némított média mellett is hallatszik, a hangerejét a telefon ébresztő-csúszkája adja
                val s = speech ?: Speech(app, AudioAttributes.USAGE_ALARM).also { speech = it }
                val end = CompletableDeferred<Unit>()
                s.say(t, app.settings.value.talkVol / 100f) { end.complete(Unit) }
                withTimeoutOrNull(150_000) { end.await() }
            } finally { if (wake.isHeld) wake.release(); stopSelf(id) }
        }
        return START_NOT_STICKY
    }

    private fun note(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("beszed", "Felolvasás", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, NOTE, Intent(this, TalkService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "beszed").setSmallIcon(R.drawable.ic_mic).setContentTitle("RunnerAPP beszél").addAction(0, "Elég", stop).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).build()
    }

    override fun onDestroy() { scope.cancel(); speech?.close(); super.onDestroy() }

    companion object {
        private const val NOTE = 3
        private const val STOP = "stop"
        /** text nélkül a reggeli köszöntést mondja. false, ha a rendszer most nem engedi. */
        fun start(ctx: Context, text: String?) = runCatching { ctx.startForegroundService(Intent(ctx, TalkService::class.java).apply { text?.let { putExtra("text", it) } }) }.isSuccess
    }
}
