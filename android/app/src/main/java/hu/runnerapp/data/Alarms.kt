package hu.runnerapp.data

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import hu.runnerapp.App
import hu.runnerapp.MainActivity
import hu.runnerapp.R
import hu.runnerapp.ui.mainSlots
import hu.runnerapp.ui.title
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Emlékeztető: kind = plan (mai edzés), food (naplózás), weight (súly) vagy own (saját szöveg). days: 1 = hétfő … 7 = vasárnap. */
@Serializable data class Alarm(val id: String, val kind: String, val text: String, /** perc éjféltől */ val at: Int, val days: List<Int> = (1..7).toList(), val on: Boolean = true,
    /** Egyszeri: csak ezen a napon szól, és ki lehet pipálni. */ val date: String = "", /** Ébresztőként csenghet, amíg le nem állítod. */ val ring: Boolean = false, val done: Boolean = false) {
    val once get() = date.isNotEmpty()
    internal val time: LocalDateTime get() = LocalDate.parse(date).atTime(LocalTime.MIN.plusMinutes(at.toLong()))
}

/** Időre szóló emlékeztetők. Alapból csak az óra rezeg: a telefon se nem szól, se nem rezeg. */
object Alarms {
    val DEFAULT = listOf(
        Alarm("plan", "plan", "Mai edzés vagy futás", 17 * 60), Alarm("food", "food", "Étkezések naplózása", 20 * 60, on = false), Alarm("weight", "weight", "Reggeli súlymérés", 7 * 60, on = false),
    )
    private const val LATE = 60L // ennyi percig pótoljuk, ha a telefon közben ki volt kapcsolva
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Mutex()

    fun of(p: Prefs): List<Alarm> = if (p.alarms.isEmpty()) DEFAULT else runCatching { json.decodeFromString<List<Alarm>>(p.alarms) }.getOrDefault(DEFAULT)

    /** Mentés; ha az időpont ma már elmúlt, legközelebb a következő napon szól. */
    fun save(s: Settings, a: Alarm, now: LocalDateTime = LocalDateTime.now()) = s.update { p ->
        val old = now.toLocalDate().minusDays(7).toString()
        val all = of(p).filter { !(it.once && it.done && it.date < old) || it.id == a.id }; val list = if (all.any { it.id == a.id }) all.map { if (it.id == a.id) a else it } else all + a
        val past = a.at <= now.hour * 60 + now.minute
        p.copy(alarms = json.encodeToString(list), told = Reminders.mark(p, "a:${a.id}", if (past && !a.once) now.toLocalDate().toString() else ""))
    }

    fun remove(s: Settings, id: String) = s.update { p -> p.copy(alarms = json.encodeToString(of(p).filter { it.id != id }), told = Reminders.told(p).minus("a:$id").entries.joinToString("\n") { "${it.key}=${it.value}" }) }

    fun next(now: LocalDateTime, p: Prefs): LocalDateTime? = upcoming(now, p).minOfOrNull { it.second }

    private fun upcoming(now: LocalDateTime, p: Prefs): List<Pair<Alarm, LocalDateTime>> = of(p).filter { it.on && !it.done }.mapNotNull { a ->
        if (a.once) a.time.takeIf { it > now }?.let { a to it }
        else (0L..7L).map { now.toLocalDate().plusDays(it) }.filter { it.dayOfWeek.value in a.days }.map { it.atTime(LocalTime.MIN.plusMinutes(a.at.toLong())) }.firstOrNull { it > now }?.let { a to it }
    }

    /** A most esedékes emlékeztetők szövege; amit már elvégeztél, arra nem szól. */
    /** Amiről már szóltunk; elhalasztás után az egyszeri kulcsa megváltozik, ezért újra szól. */
    private fun Alarm.key(today: String) = if (once) "$date $at" else today

    suspend fun due(repo: Repo, p: Prefs, now: LocalDateTime): List<Pair<Alarm, String>> {
        val t = now.toLocalDate().toString(); val told = Reminders.told(p)
        fun once(a: Alarm) = !a.done && a.time <= now && told["a:${a.id}"] != a.key(t)
        return of(p).filter { a -> if (a.once) a.on && once(a) else a.on && now.dayOfWeek.value in a.days && told["a:${a.id}"] != t && ChronoUnit.MINUTES.between(LocalDate.parse(t).atTime(LocalTime.MIN.plusMinutes(a.at.toLong())), now) in 0..LATE }.mapNotNull { a ->
            val text = when (a.kind) {
                "plan" -> repo.dao.planDays(t, t).first().firstOrNull()?.takeIf { it.type != "REST" && it.status != "done" }?.let { "Ma még vár rád: ${it.title(repo.dao.templates().first())}." }
                "food" -> { val logs = repo.dao.foodLogs(t).first(); mainSlots().filter { (k, _) -> logs.none { it.date == t && it.slot == k } }.map { it.second.lowercase() }.takeIf { it.isNotEmpty() }?.let { "Még nincs naplózva: ${it.joinToString(", ")}." } }
                "weight" -> if (repo.dao.daily().first().any { it.date == t && it.weight_kg != null }) null else "Állj mérlegre, és írd be a súlyod."
                else -> a.text
            }
            text?.let { a to it }
        }
    }

    fun canNotify(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    /** watch: csak az óra; phone: a telefon is rezeg; sound: hang is. A csatorna utólag nem módosítható, ezért módonként külön van. */
    fun channel(ctx: Context, mode: String): String {
        val id = "jelzes_$mode"
        val c = NotificationChannel(id, when (mode) { "sound" -> "Emlékeztetők hanggal"; "phone" -> "Emlékeztetők rezgéssel"; else -> "Emlékeztetők az órán" }, NotificationManager.IMPORTANCE_HIGH)
        if (mode != "sound") {
            // név szerinti cím: a számazonosító kiadásonként változhat, a csatorna viszont megmarad
            // a „néma” értesítést a karpánt kihagyhatja: ezért hangos csatorna, csendet tartalmazó hanggal
            c.setSound(Uri.parse("android.resource://${ctx.packageName}/raw/csend"), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
            // saját, érezhetetlenül rövid minta: enélkül rezgő módban a telefon a hang helyett rezegne
            c.vibrationPattern = if (mode == "phone") longArrayOf(0, 300, 200, 300) else longArrayOf(0, 1)
        }
        c.enableVibration(true)
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(c)
        return id
    }

    /** strong: háromszor egymás után jelez, hogy az órán biztosan észrevedd. */
    suspend fun show(ctx: Context, p: Prefs, key: String, title: String, text: String, route: String, strong: Boolean = p.alarmStrong, once: Alarm? = null) {
        val nm = NotificationManagerCompat.from(ctx); val id = 100 + (key.hashCode() and 0xffff)
        val open = PendingIntent.getActivity(ctx, id, Intent(ctx, MainActivity::class.java).putExtra("route", route).putExtra("note", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, channel(ctx, p.alarmMode)).setSmallIcon(R.drawable.ic_run).setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(Notification.CATEGORY_REMINDER).setAutoCancel(true).setContentIntent(open)
            .apply { once?.let { addAction(0, "Kész", act(ctx, it.id, id, DONE)); addAction(0, "10 perc múlva", act(ctx, it.id, id, LATER)) } }.build()
        try {
            repeat(if (strong) 3 else 1) { i -> if (i > 0) { delay(2500); nm.cancel(id) }; nm.notify(id, n) }
        } catch (_: SecurityException) { } // nincs engedély; a Beállítások jelzi
    }

    suspend fun run(app: App, now: LocalDateTime = LocalDateTime.now()) = lock.withLock {
        if (!app.settings.value.onboarded) return@withLock
        for ((a, text) in due(app.repo, app.settings.value, now)) {
            app.settings.update { it.copy(told = Reminders.mark(it, "a:${a.id}", a.key(now.toLocalDate().toString()))) }
            // egy órákkal ezelőtti ébresztő (kikapcsolt telefon) már csak csendben szóljon
            if (a.ring && (!a.once || ChronoUnit.MINUTES.between(a.time, now) <= LATE)) { ring(app, a); continue }
            if (a.kind == "own") Talk.remind(app, text)
            show(app, app.settings.value, a.id, if (a.kind == "own") "Emlékeztető" else a.text, text, when (a.kind) { "food" -> "food"; else -> "today" }, once = a.takeIf { it.once })
        }
    }

    private fun act(ctx: Context, id: String, note: Int, what: String) = PendingIntent.getBroadcast(ctx, note, Intent(ctx, AlarmActReceiver::class.java).setAction(what).putExtra("id", id).putExtra("note", note), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun ringChannel(ctx: Context): String {
        val c = NotificationChannel("ebreszto", "Ébresztő", NotificationManager.IMPORTANCE_HIGH)
        c.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        c.enableVibration(true); c.vibrationPattern = longArrayOf(0, 700, 500, 700, 500); c.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(c); return c.id
    }

    /** Addig cseng (az ébresztő hangerejével), amíg le nem állítják, legfeljebb tíz percig. */
    fun ring(ctx: Context, a: Alarm) {
        val id = 100 + (a.id.hashCode() and 0xffff)
        val full = PendingIntent.getActivity(ctx, id, Intent(ctx, hu.runnerapp.RingActivity::class.java).putExtra("id", a.id).putExtra("note", id).putExtra("text", a.text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, ringChannel(ctx)).setSmallIcon(R.drawable.ic_run).setContentTitle(a.text).setContentText("%02d:%02d".format(a.at / 60, a.at % 60)).setPriority(NotificationCompat.PRIORITY_MAX).setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC).setOngoing(true).setTimeoutAfter(600_000).setContentIntent(full).setFullScreenIntent(full, true)
            .addAction(0, "Leállítás", act(ctx, a.id, id, DONE)).addAction(0, "10 perc múlva", act(ctx, a.id, id, LATER)).build()
        n.flags = n.flags or Notification.FLAG_INSISTENT
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (_: SecurityException) { }
    }

    /** A jelzésre adott válasz: DONE kipipálja, LATER tíz perccel elhalasztja. */
    fun answer(app: App, id: String, note: Int, what: String, now: LocalDateTime = LocalDateTime.now()) {
        NotificationManagerCompat.from(app).cancel(note)
        val a = of(app.settings.value).firstOrNull { it.id == id } ?: return
        if (what == DONE && a.ring) Morning.woke(app, now)
        if (what == LATER) { val t = now.plusMinutes(10); save(app.settings, a.copy(id = if (a.once) a.id else a.id + "+", date = t.toLocalDate().toString(), at = t.hour * 60 + t.minute, days = emptyList(), on = true, done = false), now) }
        else if (a.once) save(app.settings, a.copy(done = true), now)
        app.remind()
    }

    private fun intent(ctx: Context, test: Boolean) = PendingIntent.getBroadcast(ctx, if (test) 71 else 70, Intent(ctx, AlarmReceiver::class.java).setAction(if (test) TEST else TICK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun set(ctx: Context, at: Long, i: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, i) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, i)
    }

    /** A következő emlékeztető vagy napi kérdés időpontja; csak a csengő ébresztő jelenik meg a telefon ébresztőjelénél. */
    fun schedule(ctx: Context, p: Prefs) {
        val now = LocalDateTime.now()
        val own = upcoming(now, p); val at = listOfNotNull(own.minOfOrNull { it.second }, Reminders.next(now, p), Morning.next(now, p)).min()
        val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(); val am = ctx.getSystemService(AlarmManager::class.java)
        // a csengő ébresztőt a rendszer is ébresztőként kezeli: alvó telefonon is percre pontos
        if (own.any { it.first.ring && it.second == at } && (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()))
            am.setAlarmClock(AlarmManager.AlarmClockInfo(ms, PendingIntent.getActivity(ctx, 72, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)), intent(ctx, false))
        else set(ctx, ms, intent(ctx, false))
    }

    /** A próba állapota: 0 = nincs, ASK = lement, megkérdezzük az eredményét, egyébként az az időpont, amikor jelezni fog. */
    val trial = MutableStateFlow(0L)
    const val ASK = -1L
    private const val STUCK = 60_000L // ha a rendszer elnyelte az időzítést, ennyi után újra lehet próbálni

    /** Egyszerre csak egy próba futhat: amíg az előző nem ért véget, az újabb koppintás nem csinál semmit. */
    fun test(ctx: Context, now: Long = System.currentTimeMillis()): Boolean {
        val old = trial.value
        if (old > 0 && now < old + STUCK || !trial.compareAndSet(old, now + 10_000)) return false
        set(ctx, now + 10_000, intent(ctx, true)); return true
    }

    /** Ami a telefonon elnyomhatja az óra rezgését is; null, ha nincs ilyen. */
    fun muted(ctx: Context): String? = when {
        ctx.getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL -> "A telefonodon be van kapcsolva a Ne zavarjanak: ilyenkor az óra is néma maradhat."
        ctx.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_SILENT -> "A telefonod most némítva van, és ez az óra rezgését is elnyomhatja. Tedd rezgőre: a gyorsbeállításoknál a hangszóró ikon."
        else -> null
    }

    const val TEST = "hu.runnerapp.PROBA"; const val TICK = "hu.runnerapp.EMLEKEZTETO"; const val DONE = "hu.runnerapp.KESZ"; const val LATER = "hu.runnerapp.KESOBB"
}

/** Időpontkor, újraindítás és frissítés után fut: jelez, majd beállítja a következőt. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val app = ctx.applicationContext as App; val r = goAsync()
        app.scope.launch {
            try {
                if (i.action == Alarms.TEST) try { Alarms.show(app, app.settings.value, "proba", "Próba értesítés", "Ha ezt az órádon érezted, minden rendben.", "today") } finally { Alarms.trial.value = Alarms.ASK }
                else { Alarms.schedule(app, app.settings.value); if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) Wake.nudge(app); if (i.action == Alarms.TICK) Morning.run(app); Alarms.run(app); if (i.action == Alarms.TICK) { Reminders.run(app); Alarms.schedule(app, app.settings.value) } }
            } finally { r.finish() }
        }
    }
}

/** „Kész”, „Leállítás” és „10 perc múlva” az értesítésből. */
class AlarmActReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) = Alarms.answer(ctx.applicationContext as App, i.getStringExtra("id").orEmpty(), i.getIntExtra("note", 0), i.action.orEmpty())
}
