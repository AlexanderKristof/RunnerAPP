package hu.runnerapp.data

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.k2fsa.sherpa.onnx.*
import hu.runnerapp.App
import hu.runnerapp.AssistActivity
import hu.runnerapp.MainActivity
import hu.runnerapp.R
import hu.runnerapp.ui.Speech
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** A „figyelsz” szó figyelése a telefonon: a hang nem megy ki az internetre, és nem kerül mentésre. */
object Wake {
    private const val M = "epoch-13-avg-2-chunk-16-left-64"
    private val FILES = listOf("encoder-$M.int8.onnx", "decoder-$M.onnx", "joiner-$M.int8.onnx", "tokens.txt")
    /** Hangokból építkező jelszófigyelő (sherpa-onnx, 3 millió paraméter). Angol hangkészletű, ezért a szó angolosan leírt alakjait keressük. */
    val pack = Pack("figyel", "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20.tar.bz2", "68447f4fbc67e70eee3a93961f36e81e98f47aef73ce7e7ca00885c6cd3616a6", 33, 90, FILES)
    /** Ahogy a modell három magyar géphang „figyelsz” szavát hallja. */
    private val FORMS = listOf("F IY1 D EH1 S", "F IY0 D EH1 S", "F IH1 D EH1 S", "F IY1 D AH1 S", "F IY1 D AE1 S", "F IH1 G Y ER0 Z", "F IH1 G Y ER0 S", "F IH1 G EH1 S", "F IH1 G D EH1 S", "F IY0 D AH1 S")

    enum class State(val hu: String) { OFF("Most nem figyel."), WAIT("Szünetel."), LISTEN("Figyel."), TALK("Beszélgetés folyik.") }
    val state = MutableStateFlow(State.OFF)
    private val holders = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** Amíg az asszisztens kártyája vagy az étkezés bemondása nyitva van, övé a mikrofon. */ fun hold(who: String, on: Boolean) { if (on) holders += who else holders -= who }
    val held get() = holders.isNotEmpty()
    /** Megvárja, amíg a figyelő elengedi a mikrofont. */ suspend fun free() { withTimeoutOrNull(1500) { while (state.value == State.LISTEN) delay(50) } }

    fun on(app: App) = app.settings.value.wake && Ear.allowed(app) && pack.check(app)
    /** Csak látható appból indítható: a rendszer a háttérből induló mikrofont tiltja. */
    fun start(app: App) { if (on(app) && state.value == State.OFF) runCatching { app.startForegroundService(Intent(app, WakeService::class.java)) } }
    fun stop(ctx: Context) { ctx.stopService(Intent(ctx, WakeService::class.java)) }

    /** Újraindítás vagy frissítés után egy koppintás kell, hogy újra figyelhessen. */
    fun nudge(app: App) { if (app.settings.value.wake && state.value == State.OFF) note(app, "Koppints, és újra figyelek", "Újraindítás után a telefon csak így engedi a mikrofont.", "today", 6) }

    fun note(app: App, title: String, text: String, route: String, id: Int = 5) {
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("valasz", "Az asszisztens válaszai", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) })
        val open = PendingIntent.getActivity(app, 500 + id, Intent(app, MainActivity::class.java).putExtra("route", route), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try { NotificationManagerCompat.from(app).notify(id, NotificationCompat.Builder(app, "valasz").setSmallIcon(R.drawable.ic_mic).setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(open).build()) } catch (_: SecurityException) { }
    }

    private fun model(ctx: Context) = OnlineModelConfig(transducer = OnlineTransducerModelConfig(pack.file(ctx, FILES[0]).path, pack.file(ctx, FILES[1]).path, pack.file(ctx, FILES[2]).path), tokens = pack.file(ctx, FILES[3]).path, numThreads = 1)

    /** Hangdarabokat kap; true, ha elhangzott a szó. */
    class Spotter(ctx: Context, own: String) : AutoCloseable {
        private val k: KeywordSpotter; private val s: OnlineStream
        init {
            val f = File(ctx.filesDir, "figyelsz.txt"); f.writeText((FORMS + own.split('/').filter { it.isNotBlank() }).distinct().joinToString("\n") { "$it @FIGYELSZ" })
            k = KeywordSpotter(null, KeywordSpotterConfig(modelConfig = model(ctx), keywordsFile = f.path, keywordsScore = 1.5f, keywordsThreshold = 0.2f)); s = k.createStream()
        }
        fun feed(x: FloatArray): Boolean {
            s.acceptWaveform(x, Ear.RATE); var hit = false
            while (k.isReady(s)) { k.decode(s); if (k.getResult(s).keyword.isNotEmpty()) { hit = true; k.reset(s) } }
            return hit
        }
        override fun close() { s.release(); k.release() }
    }

    /** Hibaüzenet, vagy null, ha megjegyezte, hogyan mondod ki a szót. */
    suspend fun teach(app: App): String? = withContext(Dispatchers.IO) {
        hold("teach", true)
        try {
            free()
            val m = Ear.mic() ?: return@withContext "A mikrofont most más használja."; val all = ArrayList<FloatArray>()
            try { m.startRecording(); val buf = ShortArray(Ear.RATE / 10); repeat(25) { Ear.read(m, buf)?.let { all += it } } } finally { runCatching { m.stop() }; m.release() }
            val got = try {
                val r = OnlineRecognizer(null, OnlineRecognizerConfig(modelConfig = model(app), decodingMethod = "greedy_search", enableEndpoint = false))
                try { val s = r.createStream(); (all + FloatArray(8000)).forEach { s.acceptWaveform(it, Ear.RATE) }; s.inputFinished(); while (r.isReady(s)) r.decode(s); r.getResult(s).tokens.toList().also { s.release() } } finally { r.release() }
            } catch (_: Throwable) { return@withContext "A jelszófigyelő ezen a telefonon nem indult el." }
            val f = form(got) ?: return@withContext "Ezt nem értettem jól. Mondd csak ennyit, tisztán: figyelsz."
            app.settings.update { p -> p.copy(wakeWords = (p.wakeWords.split('/') + f).filter { it.isNotBlank() }.distinct().takeLast(6).joinToString("/")) }
            app.repo.setSetting("s:wake_words", mapOf("forms" to app.settings.value.wakeWords)) // a PC is így ismeri fel a hangodat
            null
        } finally { hold("teach", false) }
    }

    /** Csak a szóra hasonlító alakot tanulja meg: f-fel kezdődik, és nem egy egész mondat. A modell kétnyelvű: a saját kiejtésed lehet kínai hangokkal leírva is. */
    fun form(tokens: List<String>): String? { val t = tokens.map { it.trim() }.filter { it.isNotEmpty() }; return t.takeIf { it.size in 3..7 && it[0].lowercase() == "f" && it.none { x -> '/' in x || '@' in x || '<' in x } }?.joinToString(" ") }

    /** Mikor hallgathat: nyitott asszisztensnél és hívás közben nem, zárolt telefonon csak ha megengedted. */
    fun may(app: App) = !held && app.getSystemService(AudioManager::class.java).mode == AudioManager.MODE_NORMAL && (app.settings.value.wakeLocked || RunTalk.active(app) || !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
    /** Rögzítés közben, ha a hangbemondás be van kapcsolva, hangszórón is válaszol: másképp nem tudnád, hogy hall-e. */
    fun loud(app: App) = app.settings.value.let { p -> if (Talk.head(app)) p.talkHead else p.wakeLoud || Talk.may(app, p) || RunTalk.active(app) && p.voice }

    /** A szó után: megkérdezi, mit szeretnél, és hangban végigviszi, az app megnyitása nélkül. A mentéshez itt is két igen kell. */
    suspend fun talk(app: App, say: suspend (String) -> Unit) {
        val brain = Assist(app, far = true)
        say("Igen, figyelek.")
        var misses = 0
        for (turn in 0 until 12) {
            val h = Ear.hear(app, app.settings.value.earLocal)
            if (h.text.isBlank()) { if (++misses > 1 || !brain.waits) { if (brain.waits) { say("Nem mentettem el semmit."); note(app, "Nem mentettem el semmit", "Nem hallottam választ.", "today") } else if (h.local || turn > 0) { note(app, "Nem értettem", h.error.orEmpty(), "today"); if (turn == 0) say(h.error.orEmpty()) } else say("Nem hallottam semmit. Szólj újra, ha kellek."); return }; say(brain.reply); continue }
            brain.hear(h.text)
            note(app, "„${brain.heard}”", brain.reply, brain.route ?: "today")
            say(brain.reply)
            brain.open = null
            if (!brain.waits) return
        }
    }
}

/** Háttérben is futó figyelés, állandó értesítéssel, amiről ki is kapcsolható. */
class WakeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var speech: Speech? = null
    private var usage = 0
    private var job: Job? = null
    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val app = application as App
        if (i?.action == STOP) { app.settings.update { it.copy(wake = false) }; stopSelf(); return START_NOT_STICKY }
        try { ServiceCompat.startForeground(this, 4, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) } catch (_: RuntimeException) { Wake.nudge(app); stopSelf(); return START_NOT_STICKY }
        NotificationManagerCompat.from(this).cancel(6)
        if (job == null) job = scope.launch { run(app) }
        return START_STICKY
    }

    private suspend fun run(app: App) {
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RunnerAPP:figyel")
        try {
            while (currentCoroutineContext().isActive && Wake.on(app)) {
                if (!Wake.may(app)) { Wake.state.value = Wake.State.WAIT; delay(1000); continue }
                val hit = try { lock.acquire(); listen(app) } catch (_: LinkageError) { false.also { broken = true } } finally { if (lock.isHeld) lock.release() }
                if (broken) { Wake.note(app, "A „figyelsz” most nem működik", "A jelszófigyelő ezen a telefonon nem indult el, ezért kikapcsoltam.", "settings"); app.settings.update { it.copy(wake = false) }; break }
                if (!hit) { delay(1000); continue }
                Wake.state.value = Wake.State.TALK
                if (app.visible > 0 && !RunTalk.active(app)) { withContext(Dispatchers.Main) { startActivity(Intent(app, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; delay(1500) }
                else { lock.acquire(180_000); try { withTimeoutOrNull(170_000) { Wake.talk(app) { say(app, it) } } } finally { if (lock.isHeld) lock.release() } }
            }
        } finally { stopSelf() }
    }

    private var broken = false

    /** true: elhangzott a szó; false: abba kell hagyni. */
    private suspend fun listen(app: App): Boolean = Wake.Spotter(app, app.settings.value.wakeWords).use { k ->
        val m = Ear.mic() ?: return false
        try {
            m.startRecording(); Wake.state.value = Wake.State.LISTEN; val buf = ShortArray(Ear.RATE / 10); var n = 0; val words = app.settings.value.wakeWords
            while (currentCoroutineContext().isActive) {
                if (k.feed(Ear.read(m, buf) ?: return false)) return true
                if (++n % 5 == 0 && (!Wake.may(app) || !app.settings.value.wake || app.settings.value.wakeWords != words)) return false
            }
            false
        } finally { runCatching { m.stop() }; m.release() }
    }

    private suspend fun say(app: App, text: String) {
        if (!Wake.loud(app)) { getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE)); return }
        val u = if (app.settings.value.wakeLoud) AudioAttributes.USAGE_ALARM else if (RunTalk.active(app)) AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE else AudioAttributes.USAGE_ASSISTANT
        val s = speech?.takeIf { usage == u } ?: Speech(app, u).also { speech?.close(); speech = it; usage = u }
        val end = CompletableDeferred<Unit>(); s.say(text, app.settings.value.talkVol / 100f) { end.complete(Unit) }; withTimeoutOrNull(60_000) { end.await() }
    }

    private fun note(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("figyel", "„Figyelsz” figyelése", NotificationManager.IMPORTANCE_LOW))
        val off = PendingIntent.getService(this, 4, Intent(this, WakeService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "figyel").setSmallIcon(R.drawable.ic_mic).setContentTitle("Mondd, hogy „figyelsz”").setContentText("A hang nem hagyja el a telefont.").setOngoing(true).setSilent(true).addAction(0, "Kikapcsolom", off).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).build()
    }

    override fun onDestroy() { scope.cancel(); speech?.close(); Wake.state.value = Wake.State.OFF; super.onDestroy() }
    private companion object { const val STOP = "ki" }
}
