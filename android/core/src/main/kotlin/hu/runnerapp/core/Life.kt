package hu.runnerapp.core

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlinx.serialization.Serializable

@Serializable data class Holiday(val date: String, val name: String)

/** mode: OFF (szünet), LIGHT (könnyebb), MORE (több szabadidő), RETURN (fokozatos visszatérés) */
@Serializable data class BreakSpan(val dateFrom: String, val dateTo: String, val mode: String)

@Serializable data class Weather(val temp: Double, val feels: Double? = null, val wind: Double? = null, val rainPct: Double? = null, val rain: Double? = null)

@Serializable data class DayPart(val name: String, val wet: Boolean, val pct: Double, val hour: Int, val mm: Double)
/** A nap hátralévő része: lines elmondható mondatok, tip: mikor érdemes futni. */
@Serializable data class DayWeather(val max: Double, val min: Double, val parts: List<DayPart>, val lines: List<String>, val tip: String? = null)

/** feel: -1 fázott, 0 jó volt, 1 melege volt */
@Serializable data class PastWeather(val date: String, val temp: Double? = null, val feels: Double? = null, val feel: Int? = null)
@Serializable data class OutfitInput(val now: Weather, val past: List<PastWeather> = emptyList(), val today: String, val name: String? = null, val plan: String? = null, val day: DayWeather? = null)
@Serializable data class Outfit(val kit: String, val layers: Int, val shift: Double, val lines: List<String>, val speech: String)

@Serializable data class IdeaItem(val foodId: String, val name: String, val grams: Double)
@Serializable data class MealIdea(val slot: String, val code: String, val name: String, val items: List<IdeaItem>, val totals: Macros)
@Serializable data class IdeaDay(val meals: List<MealIdea>, val totals: Macros)

@Serializable data class ShoeRun(val date: String, val distanceM: Double, val durationS: Double, val walk: Boolean = false)
@Serializable data class ShoeInput(val name: String = "", val startKm: Double? = null, val runs: List<ShoeRun>)
@Serializable data class ShoeStats(val km: Double, val runs: Int, val lines: List<String>, val milestone: Double? = null)

@Serializable data class PlanMark(val date: String, val type: String, val done: Boolean)
@Serializable
data class QuestionInput(val today: String, val freq: String, val answered: List<String>, val last: String? = null, val breaks: List<BreakSpan>, val plan: List<PlanMark>, val since: String? = null)
@Serializable data class Question(val key: String, val kind: String, val title: String, val text: String, val date: String? = null)

/** Hétköznapok: ünnepek, szünetek, futóruha az időjáráshoz, ételötletek, cipők és a rákérdezések. */
object Life {
    private val MONTHS = listOf("jan.", "febr.", "márc.", "ápr.", "máj.", "jún.", "júl.", "aug.", "szept.", "okt.", "nov.", "dec.")
    private val FIXED = mapOf((1 to 1) to "Újév", (3 to 15) to "Nemzeti ünnep", (5 to 1) to "A munka ünnepe", (8 to 20) to "Szent István ünnepe", (10 to 23) to "Nemzeti ünnep", (11 to 1) to "Mindenszentek", (12 to 24) to "Szenteste", (12 to 25) to "Karácsony", (12 to 26) to "Karácsony", (12 to 31) to "Szilveszter")
    private val MOVING = mapOf(-2 to "Nagypéntek", 0 to "Húsvét", 1 to "Húsvéthétfő", 49 to "Pünkösd", 50 to "Pünkösdhétfő")
    val SOFT = setOf("LIGHT", "RETURN")
    private val PIECES = mapOf("Tojás, egész" to 55, "Főtt tojás" to 55, "Pirítós (toast) kenyér" to 30, "Tortilla lap, búza" to 62, "Túró Rudi" to 30, "Pufasztott rizs szelet" to 9, "Abonett" to 7) // ezeket egészben eszi az ember
    private const val MOD = 2147483648L

    fun huDate(d: String): String = day(d).let { "${MONTHS[it.monthValue - 1]} ${it.dayOfMonth}." }

    /** Húsvétvasárnap (Gergely-naptár). */
    fun easter(y: Int): String {
        val a = y % 19
        val b = y / 100
        val c = y % 100
        val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
        val k = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
        val m = (a + 11 * h + 22 * k) / 451
        val n = h + k - 7 * m + 114
        return LocalDate.of(y, n / 31, n % 31 + 1).toString()
    }

    /** Magyar ünnepnap neve vagy null. */
    fun holiday(date: String): String? = day(date).let { FIXED[it.monthValue to it.dayOfMonth] ?: MOVING[daysBetween(easter(it.year), date)] }
    fun holidays(from: String, to: String): List<Holiday> = (0..daysBetween(from, to)).map { addDays(from, it) }.mapNotNull { d -> holiday(d)?.let { Holiday(d, it) } }

    /** Az adott napra érvényes időszak: átfedésnél a később kezdődő. */
    fun dayBreak(date: String, breaks: List<BreakSpan>): BreakSpan? = breaks.filter { date in it.dateFrom..it.dateTo }.maxWithOrNull(compareBy({ it.dateFrom }, { it.mode }))

    /** (mód, szorzó): OFF 0; LIGHT, MORE a beállított arány; RETURN fokozatosan ér fel a teljes mennyiségre. */
    fun dayFactor(date: String, breaks: List<BreakSpan>): Pair<String, Double> {
        val b = dayBreak(date, breaks) ?: return "" to 1.0
        return b.mode to when (b.mode) {
            "OFF" -> 0.0
            "LIGHT" -> Conf.v("light_pct") / 100
            "MORE" -> Conf.v("more_pct") / 100
            else -> (Conf.v("return_pct") / 100).let { lo -> lo + (1 - lo) * daysBetween(b.dateFrom, date) / max(1, daysBetween(b.dateFrom, b.dateTo)) }
        }
    }

    // --- időjárás és futás előtti tanács ---
    /** Az Open-Meteo órás válaszából a t (Unix-idő, mp) körüli időjárás; null, ha azt az órát nem fedi le. */
    fun weatherAt(hourly: Obj, t: Double): Weather? {
        fun col(n: String) = (hourly[n] as? List<*>).orEmpty().map { (it as? Number)?.toDouble() }
        val ts = col("time")
        val k = ts.indices.minByOrNull { abs((ts[it] ?: 0.0) - t) } ?: return null
        if (abs((ts[k] ?: 0.0) - t) > 3600) return null
        fun at(n: String, i: Int = k) = col(n).getOrNull(i)
        val pct = listOfNotNull(at("precipitation_probability"), at("precipitation_probability", k + 1))
        return Weather(at("temperature_2m") ?: return null, at("apparent_temperature"), at("wind_speed_10m"), pct.maxOrNull(), at("precipitation"))
    }

    private val DAY_PARTS = listOf(Triple("Délelőtt", 0, 12), Triple("Délután", 12, 18), Triple("Este", 18, 24))

    /** A nap hátralévő része: meddig melegszik, és délelőtt, délután, este várható-e eső. offset: a helyi idő eltérése mp-ben. */
    fun dayWeather(hourly: Obj, t: Double, offset: Long): DayWeather? {
        fun col(n: String) = (hourly[n] as? List<*>).orEmpty().map { (it as? Number)?.toDouble() }
        val temps = col("temperature_2m"); val pcts = col("precipitation_probability"); val mms = col("precipitation"); val snows = col("snowfall")
        fun pct(k: Int) = pcts.getOrNull(k) ?: 0.0
        fun mm(k: Int) = mms.getOrNull(k) ?: 0.0
        fun wet(k: Int) = pct(k) >= Conf.v("rain_pct") || mm(k) >= 0.1
        val day = (t.toLong() + offset) / 86400
        val hours = col("time").withIndex().filter { (k, x) -> x != null && (x.toLong() + offset) / 86400 == day && x + 3600 > t && temps.getOrNull(k) != null }.map { (k, x) -> k to ((x!!.toLong() + offset) / 3600 % 24).toInt() }
        if (hours.isEmpty()) return null
        fun temp(k: Int) = temps[k]!!
        val now = temp(hours[0].first); val hot = hours.maxWith(compareBy({ temp(it.first) }, { -it.second })); val cold = hours.minWith(compareBy({ temp(it.first) }, { it.second })).first
        val lines = mutableListOf<String>(); val rains = mutableListOf<String>(); val parts = mutableListOf<DayPart>()
        if (rint(temp(hot.first)) > rint(now)) lines += "Napközben ${num(temp(hot.first), 0)} fokig melegszik, ${hot.second} óra körül."
        else if (rint(temp(cold)) < rint(now)) lines += "Később ${num(temp(cold), 0)} fokig hűl."
        for ((name, a, b) in DAY_PARTS) {
            val ks = hours.filter { it.second in a until b }; if (ks.isEmpty()) continue
            val (k, hh) = ks.maxWith(compareBy({ pct(it.first) }, { mm(it.first) }, { -it.second })); val sum = ks.sumOf { mm(it.first) }
            val rain = ks.any { wet(it.first) }; val snow = ks.any { wet(it.first) && (snows.getOrNull(it.first) ?: 0.0) > 0 }
            parts += DayPart(name, rain, pct(k), hh, rnd(sum, 1))
            if (!rain) { rains += "$name nem várható eső."; continue }
            val verb = if (pct(k) >= 60 || sum >= 1) "${if (snow) "havazás" else "eső"} várható" else if (snow) "havazhat" else "eshet az eső"
            rains += if (pct(k) != 0.0) "$name $verb, a legnagyobb esély ${num(pct(k), 0)} százalék, $hh óra körül." else "$name $verb."
        }
        if (parts.any { it.wet }) lines += rains else lines += if (hours[0].second >= 12) "Ma már nem várható eső." else "Ma nem várható eső."
        // futni szárazon, reggel 6 és este 9 között a legjobb
        val run = hours.filter { it.second in 6 until 21 }; val rainy = run.filter { wet(it.first) }
        val tip = if (rainy.isEmpty()) null else if (!wet(run[0].first)) "Futni ${rainy[0].second} óra előtt érdemes, még az eső előtt."
            else rainy.last().second.takeIf { it < 20 }?.let { "Futni ${it + 1} óra után érdemes, addigra kisebb az eső esélye." }
        return DayWeather(temp(hot.first), temp(cold), parts, lines, tip)
    }

    fun outfit(i: OutfitInput): Outfit {
        val now = i.now
        val past = i.past.filter { it.temp != null }
        val feels = now.feels ?: now.temp
        fun of(p: PastWeather) = p.feels ?: p.temp!!
        val near = past.filter { it.feel != null && abs(of(it) - feels) <= 8 }.map { it.feel!!.toDouble() }.takeLast(5)
        val shift = mean(near)?.let { rnd(it * Conf.v("feel_step_c"), 1) } ?: 0.0
        val kits = Conf.items("outfits").sortedBy { it.d("max_c") }
        fun pick(t: Double) = kits.firstOrNull { t + shift <= it.d("max_c")!! } ?: kits.last()
        val kit = pick(feels)
        val wind = if ((now.wind ?: 0.0) >= 30) ", erős széllel" else if ((now.wind ?: 0.0) >= 18) ", szeles" else ""
        val felt = if (rint(feels) != rint(now.temp)) ", de ${num(feels, 0)} foknak érződik" else ""
        val lines = mutableListOf("Most ${num(now.temp, 0)} fok van$felt$wind.")
        i.day?.let { lines += it.lines }
        past.lastOrNull()?.let { p ->
            val gone = daysBetween(p.date, i.today)
            val at = if (gone == 1) "Tegnap" else if (gone == 0) "Ma korábban" else "Legutóbb (${huDate(p.date)})"
            val diff = rint(feels - of(p))
            val layers = (kit.d("layers")!! - pick(of(p)).d("layers")!!).toInt()
            fun word(n: Int) = if (n == 1) "egy réteggel" else "$n réteggel"
            val less = if (layers < 0) "${word(-layers)} kevesebb elég" else if (layers > 0) "${word(layers)} több kell" else "ugyanannyi réteg jó lesz"
            val change = if (diff != 0) "most ${abs(diff)} fokkal ${if (diff > 0) "melegebb" else "hidegebb"} van" else "most is hasonló az idő"
            val was = when (p.feel) { 1 -> ", és meleged volt"; -1 -> ", és fáztál"; 0 -> ", és jó volt a ruhád"; else -> "" }
            lines += "$at ${num(of(p), 0)} foknak érződött$was; $change, $less."
        }
        lines += "Vegyél fel: ${kit.s("name")}."
        i.day?.let { d -> pick(feels + d.max - now.temp).takeIf { it.d("layers")!! < kit.d("layers")!! }?.let { lines += "Ha a legmelegebb órákban indulsz, elég ennyi: ${it.s("name")}." } }
        if (near.isNotEmpty() && abs(shift) >= 0.5) lines += "Ezt a korábbi visszajelzéseidhez igazítottam: " + if (shift > 0) "általában meleged szokott lenni." else "általában fázni szoktál."
        if ((now.rain ?: 0.0) > 0) lines += "Esik, vigyél vékony esőkabátot és sapkát."
        else if ((now.rainPct ?: 0.0) >= Conf.v("rain_pct")) lines += "${num(now.rainPct!!, 0)}% eséllyel eső jön, egy vékony esőkabát jól jöhet."
        if (now.temp <= 1) lines += "Lehet csúszós szakasz, ott vegyél vissza a tempóból."
        if (feels >= Conf.v("hot_c")) lines += "Meleg van: vigyél vizet, keress árnyékot, és fuss lassabban a szokásosnál."
        i.day?.tip?.let { lines += it }
        if (!i.plan.isNullOrEmpty()) lines += "A mai terv: ${i.plan}."
        return Outfit(kit.s("name")!!, kit.d("layers")!!.toInt(), shift, lines, "Szia${if (i.name.isNullOrEmpty()) "" else " ${i.name}"}! ${lines.joinToString(" ")} Jó futást!")
    }

    // --- ételötletek ---
    private class Dish(val idea: Obj, val parts: List<FoodAmount>)

    private fun dishes(foods: List<FoodData>, slot: String): List<Dish> {
        val by = foods.associateBy { it.name }
        return Conf.items("meal_ideas").filter { slot in it.s("slot")!!.split("|").map(String::trim) }.mapNotNull { i ->
            val parts = i.s("items")!!.split("|").map { x ->
                val (g, n) = x.trim().split(" ", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                val f = by[n.trim()]?.takeIf { (it.allowed ?: 1) != 0 }
                val grams = g.takeIf { it.all(Char::isDigit) }?.toIntOrNull()?.takeIf { it >= 1 }
                if (f != null && grams != null) FoodAmount(f, grams.toDouble()) else null
            }
            if (parts.any { it == null }) null else Dish(i, parts.filterNotNull())
        }
    }

    private fun scaled(d: Dish, slot: String, kcal: Double): MealIdea {
        val t = Nutrition.total(d.parts).kcal
        val k = if (t > 0) (kcal / t).coerceIn(0.5, 1.8) else 1.0
        val items = d.parts.map { (f, g) -> (PIECES[f.name] ?: 5).let { s -> FoodAmount(f, (max(1, rint(g * k / s)) * s).toDouble()) } }
        return MealIdea(slot, d.idea.s("code")!!, d.idea.s("name")!!, items.map { IdeaItem(it.food.id, it.food.name, it.grams) }, Nutrition.total(items))
    }

    /** Az étkezés része a napi célból. */
    fun slotKcal(slot: String, kcal: Double): Double {
        val ss = Conf.items("meal_slots").associate { it.s("code")!! to max(0.0, it.d("share")!!) }
        return kcal * (ss[slot].nz() ?: 10.0) / max(1.0, ss.values.sum())
    }

    /** Egy ötlet egy étkezésre; kcal: az étkezésé. */
    fun mealIdea(foods: List<FoodData>, slot: String, kcal: Double, seed: Long, exclude: Collection<String> = emptyList()): MealIdea? {
        val all = dishes(foods, slot)
        val xs = all.filter { it.idea.s("code") !in exclude }.ifEmpty { all }
        return if (xs.isEmpty()) null else scaled(xs[((seed * 7919 + 17).mod(MOD) % xs.size).toInt()], slot, kcal)
    }

    /** Teljes nap ötletekből, a napi célhoz méretezve. */
    fun dayIdeas(foods: List<FoodData>, kcal: Double, protein: Double, seed: Long): IdeaDay? {
        val share = Conf.items("meal_slots").associate { it.s("code")!! to it.d("share")!! }
        val opts = share.filter { it.value > 0 }.keys.map { it to dishes(foods, it) }.filter { it.second.isNotEmpty() }
        if (opts.isEmpty()) return null
        val whole = opts.sumOf { share.getValue(it.first) }
        var x = (seed * 7919 + 17).mod(MOD)
        var best: Pair<Double, IdeaDay>? = null
        for (round in 0 until 40) {
            val used = mutableSetOf<String>()
            val meals = opts.map { (slot, xs) ->
                val free = xs.filter { it.idea.s("code")!! !in used }.ifEmpty { xs }
                x = (x * 1103515245L + 12345L).mod(MOD)
                val d = free[((x / 65536) % free.size).toInt()]
                used += d.idea.s("code")!!
                scaled(d, slot, kcal * share.getValue(slot) / whole)
            }
            fun sum(f: (Macros) -> Double) = rnd(meals.sumOf { f(it.totals) }, 1)
            val t = Macros(sum { it.kcal }, sum { it.protein }, sum { it.carbs }, sum { it.fat }, sum { it.fiber }, sum { it.salt })
            val err = max(abs(t.kcal - kcal) / kcal, max(0.0, protein * 0.9 - t.protein) / max(1.0, protein))
            if (best == null || err < best.first) best = err to IdeaDay(meals, t)
            if (err <= 0.05) break
        }
        return best!!.second
    }

    // --- cipők ---
    fun shoe(i: ShoeInput): ShoeStats {
        val rs = i.runs
        val step = Conf.v("shoe_step_km")
        val km = (i.startKm ?: 0.0) + rs.sumOf { it.distanceM } / 1000
        if (rs.isEmpty()) return ShoeStats(rnd(km, 1), 0, listOf("Ezzel a cipővel még nem futottál itt. Az első közös kör rád vár!"))
        val lines = mutableListOf("Ebben a cipőben már ${num(km)} km van, ${rs.size} alkalommal húztad fel. Szép munka!")
        val done = kotlin.math.floor(km / step) * step
        var milestone: Double? = null
        if (done > 0) {
            if (km - rs.last().distanceM / 1000 < done) {
                milestone = rnd(done)
                lines.add(0, "Átlépted a ${num(done, 0)} km-t ebben a cipőben. Gratulálok!")
            }
            lines += "${num(done + step - km)} km múlva jön a ${num(done + step, 0)}."
        }
        val runs = rs.filter { !it.walk }
        runs.maxByOrNull { it.distanceM }?.let { lines += "Ebben futottad: ${num(it.distanceM / 1000)} km, ${huDate(it.date)} Ez a cipő leghosszabb útja." }
        val fast = runs.filter { it.distanceM >= 3000 && it.durationS > 0 }
        if (fast.size > 1) fast.minBy { it.durationS / it.distanceM }.let { lines += "A leggyorsabb futása: ${pace(it.durationS / it.distanceM * 1000)} /km, ${huDate(it.date)}" }
        return ShoeStats(rnd(km, 1), rs.size, lines, milestone)
    }

    // --- kérdések: mindig csak rákérdez, magától nem változtat ---
    fun questions(i: QuestionInput): List<Question> {
        val t = i.today
        val out = mutableListOf<Question>()
        fun ask(key: String, kind: String, title: String, text: String, date: String? = null) { if (key !in i.answered) out += Question(key, kind, title, text, date) }
        val here = dayBreak(t, i.breaks)
        val gone = i.last?.let { daysBetween(it, t) } ?: 0
        val weekday = day(t).dayOfWeek.value - 1
        val away = i.last != null && gone >= Conf.v("away_days")
        if (away && here == null) ask("away:${i.last}", "away", "Jó újra látni!", "$gone napja nem volt mozgásod. Betegség vagy szünet miatt maradt ki? Kérsz egy könnyebb visszatérést?")
        if (i.freq != "off" && !i.since.isNullOrEmpty() && here?.mode != "OFF") {
            val start = if (i.freq == "week") addDays(t, -weekday) else t.take(8) + "01"
            if (i.since < start) ask("plan:$start", "plan", if (i.freq == "week") "Új hét, új terv?" else "Új hónap, új terv?", "Marad az eddigi terv, vagy változtatsz valamin?")
        }
        val missed = i.plan.lastOrNull { it.type != "REST" && !it.done && daysBetween(it.date, t) in 1..weekday && dayFactor(it.date, i.breaks).first != "OFF" }
        if (missed != null && !away) ask("missed:${missed.date}", "missed", "Kimaradt egy edzés", "A(z) ${huDate(missed.date)} edzés kimaradt, ez belefér. Átrendezzem a hét hátralévő részét?", missed.date)
        val open = i.plan.filter { it.type != "REST" && !it.done }.map { it.date }.toSet()
        holidays(t, addDays(t, 10)).firstOrNull { dayBreak(it.date, i.breaks) == null && it.date in open }?.let {
            ask("holiday:${it.date}", "holiday", "Jön: ${it.name}", "${huDate(it.date)} ünnepnap, és edzés van rá tervezve. Marad így, vagy legyen pihenő vagy könnyebb időszak?", it.date)
        }
        return out
    }
}
