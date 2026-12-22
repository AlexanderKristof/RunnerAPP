package hu.runnerapp.data

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.*
import hu.runnerapp.App
import hu.runnerapp.MainActivity
import hu.runnerapp.R
import hu.runnerapp.core.*
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** Napi kérdés, tervkérdések és vasárnapi összegzés. Mindegyik egyszer szól, és a Beállításokban külön kikapcsolható. */
object Reminders {
    private val WEEKLY: LocalTime = LocalTime.of(18, 0)
    private val LATE: LocalTime = LocalTime.of(21, 0)

    class Note(val kind: String, val key: String, val title: String, val text: String, val route: String)

    private val lock = kotlinx.coroutines.sync.Mutex()

    /** Feljegyzi, hogy erről már szóltunk. */
    fun mark(p: Prefs, kind: String, key: String) = (told(p) + (kind to key)).entries.joinToString("\n") { "${it.key}=${it.value}" }

    fun told(p: Prefs) = p.told.lines().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()

    /** A következő ébresztés: a napi kérdés vagy a vasárnap esti összegzés ideje, amelyik előbb jön. */
    fun next(now: LocalDateTime, p: Prefs): LocalDateTime {
        val day = now.toLocalDate(); val at = LocalTime.MIN.plusMinutes(p.notifyAt.toLong())
        return (0L..7L).flatMap { i -> day.plusDays(i).let { d -> listOfNotNull(d.atTime(at), if (d.dayOfWeek == DayOfWeek.SUNDAY) d.atTime(WEEKLY) else null) } }.filter { it > now }.min()
    }

    suspend fun due(repo: Repo, p: Prefs, now: LocalDateTime): List<Note> {
        if (repo.dao.goal().first() == null || now.toLocalTime() < LocalTime.MIN.plusMinutes(p.notifyAt.toLong())) return emptyList()
        val t = now.toLocalDate().toString(); val done = told(p); val out = mutableListOf<Note>()
        if (p.notifyWeek && now.dayOfWeek == DayOfWeek.SUNDAY && now.toLocalTime() >= WEEKLY && done["week"] != t) {
            val s = repo.snapshot(); val ws = monday(t); val runs = s.runs.filter { localDate(it.start_time) in ws..t }; val ses = s.sessions.count { it.date in ws..t && it.id in s.setsBySession }
            val id = repo.periodReport("WEEK", t)?.let { "report/${uid("report", "WEEK:$t")}" } ?: "today"
            out += Note("week", t, "Kész a heted összegzése", if (runs.isEmpty() && ses == 0) "Ez a hét a pihenésé volt. Jövő héten új lappal indulunk." else "${num(runs.sumOf { it.distance_m } / 1000)} km futás és $ses edzés. Nézd meg, mi ment jól!", id)
        }
        if (now.toLocalTime() >= LATE) return out
        if (p.notifyRun && done["run"] != t && (repo.setting("s:run_today") as? Map<*, *>)?.get("date") != t && repo.snapshot().runs.none { localDate(it.start_time) == t }) {
            val plan = repo.dao.planDays(t, t).first().firstOrNull()
            out += Note("run", t, "Ma futsz?", if (plan?.type == "RUN" && plan.status != "done") "A mai tervben futás van. Megnézem hozzá az időjárást is." else "Ha igen, megnézem az időjárást, és segítek öltözni.", "runtoday")
        }
        if (p.notifyAsk) repo.questions().firstOrNull { it.key != done["ask"] }?.let { out += Note("ask", it.key, it.title, it.text, "today") }
        return out
    }

    fun show(ctx: Context, n: Note) {
        val nm = NotificationManagerCompat.from(ctx)
        ctx.getSystemService(NotificationManager::class.java).deleteNotificationChannel("remind") // az 1.1 hangos csatornája
        val channel = Alarms.channel(ctx, (ctx.applicationContext as App).settings.value.alarmMode)
        val id = 10 + listOf("run", "ask", "week").indexOf(n.kind)
        fun open(code: Int, route: String) = PendingIntent.getActivity(ctx, code, Intent(ctx, MainActivity::class.java).putExtra("route", route).putExtra("note", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(ctx, channel).setSmallIcon(R.drawable.ic_run).setContentTitle(n.title).setContentText(n.text).setStyle(NotificationCompat.BigTextStyle().bigText(n.text)).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(open(id, if (n.kind == "run") "today" else n.route))
        if (n.kind == "run") b.addAction(0, "Igen, futok", open(id + 10, "runtoday")).addAction(0, "Ma nem", PendingIntent.getBroadcast(ctx, id, Intent(ctx, AnswerReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        try { nm.notify(id, b.build()) } catch (_: SecurityException) { } // nincs engedély: a kérdés a Ma oldalon ott van
    }

    suspend fun run(app: App, now: LocalDateTime = LocalDateTime.now()) {
        if (!app.settings.value.onboarded) return
        // az időzítő és a háttérmunka egyszerre is ébredhet: kétszer ne szóljon
        lock.withLock { for (n in due(app.repo, app.settings.value, now)) {
            show(app, n)
            app.settings.update { p -> p.copy(told = mark(p, n.kind, n.key)) }
        } }
    }

    fun schedule(ctx: Context, p: Prefs, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        val now = LocalDateTime.now()
        WorkManager.getInstance(ctx).enqueueUniqueWork("remind", policy, OneTimeWorkRequestBuilder<RemindWorker>().setInitialDelay(Duration.between(now, next(now, p)).plusSeconds(5)).build())
    }
}

class RemindWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        try { app.sync.sync(); app.chores(); Reminders.run(app) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        Alarms.schedule(app, app.settings.value)
        // a futó munka után fűzve: REPLACE saját magát szakítaná félbe
        Reminders.schedule(app, app.settings.value, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }
}

/** „Ma nem” az értesítésből, az app megnyitása nélkül. */
class AnswerReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val app = ctx.applicationContext as App; val r = goAsync()
        NotificationManagerCompat.from(ctx).cancel(10)
        app.scope.launch { try { app.repo.setSetting("s:run_today", mapOf("date" to today(), "run" to false)) } finally { r.finish() } }
    }
}
