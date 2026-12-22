package hu.runnerapp.data

import hu.runnerapp.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Egy kérdés vagy válasz a beszélgetésben. */
class Turn(val user: Boolean, val text: String)

/** Opcionális AI-magyarázat a felhasználó saját Claude API-kulcsával. Csak összesített mutatók mennek ki, GPS-útvonal soha. */
object Ai {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(5, TimeUnit.MINUTES).build()
    const val SYSTEM = "Egy hobbisportoló futó- és erőedzője vagy. A felhasználói üzenet elején JSON-ban megkapod a már kiszámolt, összesített mutatókat és a szabályalapú elemző megállapításait. " +
        "Magyarul, tegezve, közvetlenül írj. Csak a kapott számokra támaszkodj; ha egy kérdéshez hiányzik adat, mondd meg, mi hiányzik. A tempó mp/km-ben van, a szövegben perc:mp/km alakban írd. " +
        "Legfeljebb 150 szó, sima szöveg, markdown és felsorolásjelek nélkül. Fájdalomnál, betegségnél vagy tartósan szokatlan pulzusnál pihenést és orvosi vizsgálatot javasolj, edzést ne."

    /** Összefoglaló az elmúlt 4 hétről a szabad kérdésekhez. */
    fun overview(s: Snapshot, month: PeriodReport?): JsonObject = buildJsonObject {
        put("ma", today())
        s.goal?.let { g -> putJsonObject("cel") { put("elsodleges", g.primary_goal); put("mod", g.mode); put("kcal_edzesnap", g.kcal_train); put("kcal_pihenonap", g.kcal_rest); put("feherje_g", g.protein_g); parse<TargetEvent>(g.target_event)?.let { put("verseny", CoreJson.encodeToJsonElement(it)) } } }
        put("pulzuszona_hatarok", CoreJson.encodeToJsonElement(s.bounds)); put("becsult_5km_mp", rint(s.est5k()))
        month?.let { put("utolso_30_nap", CoreJson.encodeToJsonElement(it)) }
        putJsonArray("utolso_futasok") { s.runs.take(8).forEach { r -> add(buildJsonObject { val m = s.metricsOf(r); put("datum", localDate(r.start_time)); put("tipus", r.run_type); put("tav_m", rint(m.distanceM)); put("tempo", rnd(m.avgPace)); m.avgHr?.let { put("pulzus", it) }; m.z2Pace?.let { put("z2_tempo", it) }; m.decoupling?.let { put("drift_szazalek", it) } }) } }
    }

    fun report(r: CoachReport): JsonObject = buildJsonObject {
        put("jelentes", r.scope); put("datum", r.date)
        put("mutatok", Json.parseToJsonElement(r.metrics)); put("megallapitasok", Json.parseToJsonElement(r.findings))
    }

    fun body(model: String, context: JsonObject, turns: List<Turn>): JsonObject = buildJsonObject {
        put("model", model); put("max_tokens", 16000); put("system", SYSTEM); put("fallbacks", "default")
        putJsonObject("output_config") { put("effort", "low") }
        putJsonArray("messages") { turns.forEachIndexed { i, t -> addJsonObject { put("role", if (t.user) "user" else "assistant"); put("content", if (i == 0) "Adatok:\n$context\n\n${t.text}" else t.text) } } }
    }

    /** A válasz szövege, vagy érthető hiba. */
    fun answer(code: Int, text: String): String {
        val j = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        if (code != 200) throw IOException(when (code) {
            401 -> "Hibás API-kulcs. Ellenőrizd a Beállításokban."; 403 -> "Ennek a kulcsnak nincs jogosultsága ehhez."; 404 -> "Nincs ilyen modell. Ellenőrizd a nevét a Beállításokban."
            429 -> "Elérted a kulcsod korlátját, próbáld később."; in 500..599 -> "A Claude API most nem válaszol, próbáld később."
            else -> "Hiba ($code): ${((j?.get("error") as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull ?: "ismeretlen"}"
        })
        val out = (j?.get("content") as? JsonArray).orEmpty().mapNotNull { b -> (b as? JsonObject)?.takeIf { (it["type"] as? JsonPrimitive)?.contentOrNull == "text" }?.let { (it["text"] as? JsonPrimitive)?.contentOrNull } }.joinToString("").trim()
        if ((j?.get("stop_reason") as? JsonPrimitive)?.contentOrNull == "refusal" || out.isEmpty()) throw IOException("Erre most nem érkezett válasz. Fogalmazd át a kérdést.")
        return out
    }

    suspend fun ask(p: Prefs, context: JsonObject, turns: List<Turn>): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("https://api.anthropic.com/v1/messages").header("x-api-key", p.aiKey.trim()).header("anthropic-version", "2026-10-21").header("anthropic-beta", "server-side-fallback-2026-07-01")
            .post(body(p.aiModel, context, turns).toString().toRequestBody("application/json".toMediaType())).build()
        try { http.newCall(req).execute().use { answer(it.code, it.body!!.string()) } } catch (e: java.net.UnknownHostException) { throw IOException("Nincs internetkapcsolat.") }
    }
}
