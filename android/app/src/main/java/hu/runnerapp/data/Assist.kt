package hu.runnerapp.data

import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import hu.runnerapp.App
import hu.runnerapp.core.*
import hu.runnerapp.ui.daysText
import hu.runnerapp.ui.huDate
import hu.runnerapp.ui.title
import java.time.LocalDateTime
import java.util.UUID
import kotlinx.coroutines.flow.first

/** Egy beszélgetés az asszisztenssel. Semmit nem ment el, amíg kétszer jóvá nem hagyták (mehet, biztosan). */
class Assist(private val app: App, /** Háttérben, képernyő nélkül: oldalt nem nyit, az értesítés visz oda. */ private val far: Boolean = false, /** Próba a Tanítás fülön. */ private val trial: Boolean = false) {
    var heard by mutableStateOf(""); private set
    /** A jóváhagyásra váró kérés. */ var ask by mutableStateOf<Ask?>(null); private set
    /** Már egyszer jóváhagyta, a megerősítésre várunk. */ var sure by mutableStateOf(false); private set
    /** Amit az app válaszol: ez látszik, és ha szabad, el is hangzik. */ var reply by mutableStateOf(""); private set
    /** Megnyitandó oldal, például a kért futás. */ var route by mutableStateOf<String?>(null); private set
    /** Naptárengedély nélkül: a naptár app kitöltött lapja. */ var open by mutableStateOf<Intent?>(null)

    /** A modell épp dolgozik. */ var thinking by mutableStateOf(false); private set
    /** Mi válaszolt: a beépített válasz kódja, vagy "" a helyi modellnél. */ var kind = ""; private set
    /** Nem született válasz, a reply csak az okot mondja. */ var failed = false; private set

    /** A PC-n futó helyi modell; semmit nem tud elmenteni, csak szöveget ad. */
    private suspend fun model(text: String, more: Boolean = false, spare: (suspend () -> String)? = null) {
        thinking = true; reply = "Gondolkodom…"
        try { val r = app.sync.ask(text, more); if (r.text != null) { reply = r.shown; kind = "" } else if (spare != null) reply = spare() else { reply = r.error.orEmpty(); failed = true } } finally { thinking = false }
    }

    private fun day(d: String) = when (d) { today() -> "ma"; addDays(today(), 1) -> "holnap, ${huDate(d, true)}"; else -> huDate(d, true) + if (d.take(4) != today().take(4)) " (${d.take(4)})" else "" }

    val name get() = ask?.let { it.text ?: if (it.ring == true) "Ébresztő" else "Emlékeztető" }.orEmpty()

    /** Mikor szóljon, olvasva; null, ha az időpont még hiányzik. */
    fun whenText(a: Ask): String? = a.at?.let { t -> (a.days?.let { if (it.size == 7) "minden nap" else daysText(it) } ?: a.date?.let(::day) ?: return null) + ", " + Assistant.spoken(t).substringBefore(' ').let { p -> if (t == 720) "délben" else "$p ${clock(t)}" } }
    fun clock(t: Int) = "%d:%02d".format(t / 60, t % 60)

    private fun describe(a: Ask): String {
        val rest = a.rest?.let { " A tervben ${day(it).substringBefore(',')} pihenőnap lesz." }.orEmpty()
        if (a.kind == "rest") return "Rendben, ${day(a.rest!!)} pihenőnap lesz a tervben. Mehet?"
        val t = a.at ?: return "Hány órakor szóljak?"
        val d = a.days?.let { if (it.size == 7) "minden nap" else it.joinToString(", ") { i -> hu.runnerapp.ui.DAYS[i - 1] } } ?: day(a.date!!)
        return "${if (a.ring == true) "Csengő ébresztő" else "Emlékeztető"}: $name, $d, ${Assistant.spoken(t)}.${if (a.calendar == true) " A naptárba is beírom." else ""}$rest Mehet?"
    }

    suspend fun hear(text: String, now: LocalDateTime = LocalDateTime.now()) {
        if (text.isBlank()) return
        heard = text.trim(); route = null; val old = ask; val known = app.repo.taught(); if (old == null) heard = known.fix(heard); val a = Assistant.parse(heard, now, old); kind = a.kind; failed = false
        when (a.kind) {
            in ANSWERS -> { ask = null; sure = false; val w = known.wish(a.kind); if (w == null) reply = Answers.of(app, a.kind) else model(heard, w == MORE) { Answers.of(app, a.kind) } }
            "meal" -> { ask = null; sure = false; reply = if (far) "Értettem. Az étkezést az értesítésből nyisd meg, ott tudod jóváhagyni." else "Megnyitom, ott jóváhagyhatod."; route = "meal_voice?text=" + java.net.URLEncoder.encode(heard, "UTF-8").replace("+", "%20") }
            "yes" -> if (old != null) yes(now) else reply = "Mit jegyezzek meg?"
            "no" -> no()
            "remind", "rest" -> {
                // a pihenőnapot csak akkor ajánljuk fel, ha aznapra tényleg van terv; fél napra szóló mondatnál a futás még mehet máskor
                val row = a.rest?.let { d -> app.repo.dao.planDays(d, d).first().firstOrNull()?.takeIf { it.type != "REST" && it.status != "done" } }
                if (a.rest != null || old == null) { planned = row != null; restDay = null }; sure = false
                if (a.kind == "rest" && row == null) { ask = null; reply = "${day(a.rest!!).replaceFirstChar { it.uppercase() }} amúgy sincs edzés a tervben." }
                else set(a.copy(rest = a.rest.takeIf { row != null && !(a.kind == "remind" && a.partial && old?.rest == null) }), a.rest)
            }
            "plan" -> { val d = addDays(today(), if (a.date == "+1") 1 else 0); reply = (app.repo.dao.planDays(d, d).first().firstOrNull()?.let { p -> val run = p.run_plan.takeIf { p.type == "RUN" }?.let { parse<RunPlan>(it) }
                "${if (a.date == "+1") "Holnap" else "Ma"}: ${p.title(app.repo.dao.templates().first())}${run?.let { ", " + num(it.distanceKm) + " kilométer" }.orEmpty()}${if (p.status == "done") ". Már megvan, szép munka" else ""}." } ?: "Erre a napra még nincs terv."); ask = null; route = null }
            "list" -> { ask = null; val l = waiting(); reply = if (l.isEmpty()) "Nincs várakozó emlékeztetőd." else l.take(5).joinToString(" ") { "${it.text}: ${day(it.date).substringBefore(',')}, ${Assistant.spoken(it.at)}." } }
            "run" -> { ask = null; val r = app.repo.dao.runs().first().filter { it.run_type != "WALK" }.maxByOrNull { it.start_time }; reply = if (r == null) "Még nincs rögzített futásod." else "A legutóbbi futásod: ${num(r.distance_m / 1000)} kilométer.${if (far) "" else " Megnyitom."}"; route = r?.let { "run/${it.id}" } }
            else -> if (old == null && (trial || app.settings.value.serverUrl.isNotBlank())) model(heard) else reply = "Ezt nem értettem. Mondd például így: „Holnap délután ötkor emlékeztess, hogy vigyem el az autót.”"
        }
    }

    private companion object { val ANSWERS = setOf("day", "advice", "food", "weather", "sleep", "how", "week") }

    /** Aznapra van-e terv, és melyik napra szólt a kihagyás. */ var planned by mutableStateOf(false); private set
    var restDay by mutableStateOf<String?>(null); private set

    private fun set(a: Ask, rest: String?) { ask = a; if (rest != null) restDay = rest; reply = describe(a) }

    /** Kézi javítás a kártyán; a jóváhagyás elölről kezdődik. */
    fun edit(f: (Ask) -> Ask) { val a = ask ?: return; sure = false; ask = f(a); reply = describe(ask!!) }
    fun setTime(t: Int, now: LocalDateTime = LocalDateTime.now()) = edit { a -> a.copy(at = t, other = null, date = if (a.days != null) null else a.date ?: today().let { d -> if (t > now.hour * 60 + now.minute) d else addDays(d, 1) }) }

    fun past(a: Ask, now: LocalDateTime = LocalDateTime.now()) = a.days == null && a.date != null && a.at != null && java.time.LocalDate.parse(a.date).atStartOfDay().plusMinutes(a.at!!.toLong()) <= now
    fun ready(now: LocalDateTime = LocalDateTime.now()) = ask?.let { it.kind == "rest" || it.at != null && !past(it, now) } == true

    fun no() { if (sure) { sure = false; ask?.let { reply = describe(it) } } else { reply = if (ask != null) "Rendben, nem mentettem el semmit." else "Rendben."; ask = null; restDay = null } }

    /** Első igen: megerősítést kér. Második: elmenti. */
    suspend fun yes(now: LocalDateTime = LocalDateTime.now()) {
        val a = ask ?: return
        if (!ready(now)) { reply = if (a.at == null) "Hány órakor szóljak?" else "Ez az időpont már elmúlt. Mondj egy későbbit."; return }
        if (!sure) { sure = true; reply = "Biztos?"; return }
        val done = mutableListOf<String>()
        a.rest?.let { d -> app.repo.dao.planDays(d, d).first().firstOrNull()?.takeIf { it.status != "done" }?.let { app.repo.editPlanDay(PlanDay(d, "REST")); done += "a tervben pihenőnap lett" } }
        if (a.kind == "remind") {
            val al = Alarm(UUID.randomUUID().toString().take(8), "own", name, a.at!!, a.days.orEmpty(), date = if (a.days == null) a.date!! else "", ring = a.ring == true)
            Alarms.save(app.settings, al, now); app.remind(); done.add(0, if (al.ring) "az ébresztő beállítva" else "az emlékeztető beállítva")
            if (a.calendar == true) {
                val to = if (Calendars.allowed(app)) runCatching { Calendars.add(app, al) }.getOrNull() else null
                if (to != null) done += "a naptárba is bekerült ($to)" else { open = Calendars.open(al); done += "a naptárban még mentsd el" }
            }
        }
        reply = "Kész: ${done.joinToString(", ")}."; ask = null; sure = false; restDay = null
    }

    fun waiting() = Alarms.of(app.settings.value).filter { it.once && !it.done && it.on }.sortedWith(compareBy({ it.date }, { it.at }))
}
