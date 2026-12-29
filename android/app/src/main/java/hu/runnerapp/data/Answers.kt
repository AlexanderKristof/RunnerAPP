package hu.runnerapp.data

import hu.runnerapp.App
import hu.runnerapp.core.*
import hu.runnerapp.ui.huDate
import hu.runnerapp.ui.pace
import kotlinx.coroutines.flow.first

/** Kérdések a Coachhoz: a válasz mindig a saját adatokból jön, kitalált szám nélkül. */
object Answers {
    private fun hm(min: Int) = listOfNotNull(if (min >= 60) "${min / 60} óra" else null, if (min % 60 > 0) "${min % 60} perc" else null).joinToString(" ")

    suspend fun of(app: App, kind: String): String = when (kind) {
        "day" -> Morning.text(app).removePrefix("Jó reggelt! ").removeSuffix(" Szép napot!")
        "advice" -> app.repo.advice().take(3).joinToString(" ") { it.text }.ifEmpty { "Ma nincs külön teendő, haladj a terv szerint." }
        "time" -> { val p = app.repo.dao.planDays(today(), today()).first().firstOrNull(); val n = app.repo.timeNeed(p)
            listOfNotNull(if (n == null) "Mára nincs edzés a tervben." else "Ma: ${n.text(p!!.type == "RUN").replaceFirstChar { it.lowercase() }}", app.repo.typicalTime()).joinToString(" ") }
        "food" -> food(app.repo)
        "weather" -> (runCatching { WeatherApi.place(app, app.repo)?.let { WeatherApi.fetchDay(it.first, it.second) } }.getOrNull())?.let { (x, d) ->
            (listOf("Most ${num(x.temp, 0)} fok van" + (x.feels?.takeIf { Math.rint(it) != Math.rint(x.temp) }?.let { ", ${num(it, 0)} foknak érződik." } ?: ".")) + d?.lines.orEmpty() + listOfNotNull(d?.tip)).joinToString(" ") } ?: "Az időjárást most nem érem el."
        "sleep" -> app.repo.dao.daily().first().filter { (it.sleep_min ?: 0) > 0 }.maxByOrNull { it.date }?.let { d -> (if (d.date == today()) "Ma éjjel ${hm(d.sleep_min!!)} alvásod volt." else "A mai alvásod még nem érkezett meg az óráról. A legutóbbi, ${huDate(d.date, true)}: ${hm(d.sleep_min!!)}.") } ?: "Még nincs alvásadat az órádról."
        "how" -> last(app.repo)?.let { r -> val v = app.repo.runView(r.id); val fs = v?.report?.findings.orEmpty().filter { it.main && it.section in setOf("good", "improve") }.take(2)
            "${huDate(localDate(r.start_time), true).replaceFirstChar { it.uppercase() }}: ${num(r.distance_m / 1000)} kilométer, átlagtempó ${pace(r.duration_s / maxOf(1.0, r.distance_m) * 1000)}." + (r.avg_hr?.let { " Átlagpulzus ${num(it, 0)}." } ?: "") + fs.joinToString("") { " " + it.text } } ?: "Még nincs rögzített futásod."
        "week" -> app.repo.dao.runs().first().filter { it.run_type != "WALK" && localDate(it.start_time) >= monday() }.let { if (it.isEmpty()) "Ezen a héten még nem futottál." else "Ezen a héten ${it.size} futásod volt, összesen ${num(it.sumOf { r -> r.distance_m } / 1000)} kilométer." }
        else -> ""
    }

    suspend fun last(repo: Repo): Run? = repo.dao.runs().first().filter { it.run_type != "WALK" }.maxByOrNull { it.start_time }

    private suspend fun food(repo: Repo): String {
        val g = repo.dao.goal().first() ?: return "Még nincs napi célod beállítva."; val t = today(); val kt = repo.kcalTarget(g, repo.dao.planDays(t, t).first().firstOrNull()); val d = repo.foodDays(t).firstOrNull { it.date == t }
        val k = kt - (d?.kcal ?: 0.0); val p = g.protein_g - (d?.protein ?: 0.0)
        return (if (d == null) "Ma még nem naplóztál ételt." else "Eddig ${num(d.kcal, 0)} kalóriát és ${num(d.protein, 0)} gramm fehérjét ettél.") + (if (k > 0) " Még ${num(k, 0)} kalória fér bele" else " A mai kalóriacél megvan") + (if (p > 5) ", és ${num(p, 0)} gramm fehérje van hátra." else ", és a fehérje is megvan.")
    }
}
