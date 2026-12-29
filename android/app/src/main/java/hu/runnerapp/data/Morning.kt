package hu.runnerapp.data

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.PowerManager
import hu.runnerapp.App
import hu.runnerapp.core.*
import hu.runnerapp.track.RecState
import hu.runnerapp.ui.huDate
import hu.runnerapp.ui.title
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.flow.first

/** Reggeli köszöntés: ha az óra szerint (vagy a telefon használatából) már felébredtél, elmondja a napot. Naponta egyszer. */
object Morning {
    private const val EVERY = 5L // perc: a köszöntés idejében ilyen sűrűn nézi meg, ébren vagy-e
    private const val EARLY = 4 * 60 // ennél korábban véget ért alvás még csak éjszakai felkelés

    private fun minute(t: LocalDateTime) = t.hour * 60 + t.minute
    private fun greeted(p: Prefs, now: LocalDateTime) = Reminders.told(p)["morning"] == now.toLocalDate().toString()

    /** Mikor kell legközelebb megnézni; null, ha ki van kapcsolva. */
    fun next(now: LocalDateTime, p: Prefs): LocalDateTime? {
        if (!p.morning || !p.onboarded || p.morningTo <= p.morningFrom) return null
        val from = now.toLocalDate().atTime(LocalTime.MIN.plusMinutes(p.morningFrom.toLong()))
        return if (now < from) from else if (!greeted(p, now) && minute(now) < p.morningTo) now.plusMinutes(EVERY) else from.plusDays(1)
    }

    /** Az óra szerint véget ért az éjszakai alvás. */
    private suspend fun slept(app: App, now: LocalDateTime): Boolean {
        val t = now.toLocalDate().toString()
        runCatching { app.health.importDaily(1) } // engedély nélkül nem ad semmit
        val end = app.repo.dao.daily().first().firstOrNull { it.date == t }?.sleep?.let { parse<SleepData>(it) }?.end ?: return false
        return end.take(10) == t && runCatching { LocalDateTime.parse(end.take(16)) }.getOrNull()?.let { minute(it) >= EARLY && it <= now } == true
    }

    private fun using(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isInteractive && !ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    /** Ne zavarjanak, hívás vagy futás közben vár: a következő alkalommal újra megnézi. */
    private fun quiet(app: App) = app.getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL ||
        app.getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL || app.recorder.flow.value.state != RecState.IDLE

    /** Szólhat-e hangosan; ha nem, csak az értesítés jön. */
    fun loud(ctx: Context, p: Prefs) = if (Talk.head(ctx)) p.talkHead else p.morningLoud && (p.morningMuted || ctx.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_NORMAL)

    suspend fun run(app: App, now: LocalDateTime = LocalDateTime.now()) {
        val p = app.settings.value
        if (!p.morning || !p.onboarded || greeted(p, now) || minute(now) !in p.morningFrom until p.morningTo || quiet(app)) return
        if (Reminders.told(p)["woke"] != now.toLocalDate().toString() && !using(app) && !slept(app, now)) return
        app.settings.update { it.copy(told = Reminders.mark(it, "morning", now.toLocalDate().toString())) }
        // máshol, vagy ha nem tudni, hol vagy, csak az értesítés jön
        if (!loud(app, p) || (p.home.isNotEmpty() && Place.atHome(app, p) != true) || !TalkService.start(app, null)) greet(app)
    }

    /** A leállított csengő ébresztő biztos jele az ébredésnek. */
    fun woke(app: App, now: LocalDateTime) { if (minute(now) >= EARLY && minute(now) < 12 * 60) app.settings.update { it.copy(told = Reminders.mark(it, "woke", now.toLocalDate().toString())) } }

    /** Összeállítja a szöveget, és értesítésben is megmutatja. */
    suspend fun greet(app: App): String {
        val t = text(app)
        Alarms.show(app, app.settings.value, "reggel", "Jó reggelt!", t.substringAfter("Jó reggelt! "), "today", strong = false)
        return t
    }

    suspend fun text(app: App, now: LocalDateTime = LocalDateTime.now()): String {
        val t = now.toLocalDate().toString(); val out = mutableListOf("Jó reggelt!", "Ma ${huDate(t, true)} van.")
        app.repo.dao.daily().first().firstOrNull { it.date == t }?.sleep_min?.takeIf { it > 0 }?.let { m -> out += (listOfNotNull(if (m >= 60) "${m / 60} órát" else null, if (m % 60 > 0) "${m % 60} percet" else null).joinToString(" ") + " aludtál.") }
        val plan = app.repo.dao.planDays(t, t).first().firstOrNull(); val run = plan?.takeIf { it.type == "RUN" && it.status != "done" }
        val w = runCatching { WeatherApi.place(app, app.repo)?.let { WeatherApi.fetchDay(it.first, it.second) } }.getOrNull()
        if (w != null) {
            val (x, day) = w; val feels = x.feels
            out += "Most ${num(x.temp, 0)} fok van" + (if (feels != null && rint(feels) != rint(x.temp)) ", ${num(feels, 0)} foknak érződik." else ".")
            day?.let { d -> out += d.lines; if (run != null) d.tip?.let { out += it } }
        }
        out += when {
            plan == null -> "Mára nincs edzés a tervben."
            plan.type == "REST" -> "Ma pihenőnap van."
            plan.status == "done" -> "A mai edzés már megvan, szép munka."
            else -> "A mai program: ${plan.title(app.repo.dao.templates().first())}${run?.let { r -> parse<RunPlan>(r.run_plan)?.let { ", ${num(it.distanceKm)} kilométer" } }.orEmpty()}."
        }
        val left = Alarms.of(app.settings.value).filter { it.on && !it.done && it.kind == "own" && (if (it.once) it.date == t else now.dayOfWeek.value in it.days) && it.at > minute(now) }.sortedBy { it.at }
        left.take(5).forEach { out += "%d:%02d-kor: %s.".format(it.at / 60, it.at % 60, it.text.trimEnd('.', '!')) }
        runCatching { Calendars.today(app, now) }.getOrDefault(emptyList()).filter { e -> left.none { it.text == e.second } }.take(5).forEach { (at, title) -> out += (if (at == null) "A naptárban egész nap: " else "A naptárban %d:%02d-kor: ".format(at / 60, at % 60)) + title.trimEnd('.', '!') + "." }
        return (out + "Szép napot!").joinToString(" ")
    }
}
