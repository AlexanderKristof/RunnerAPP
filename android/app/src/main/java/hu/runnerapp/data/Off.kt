package hu.runnerapp.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Open Food Facts (nyílt adatbázis, ODbL). */
object Off {
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()
    private const val FIELDS = "code,product_name,product_name_hu,brands,nutriments,serving_quantity"
    private const val BASE = "https://world.openfoodfacts.org"

    /** Termék → étel; ha hiányzik a név vagy a kalória, null. */
    fun parse(p: JsonObject): Food? {
        fun str(k: String) = (p[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
        val n = p["nutriments"] as? JsonObject ?: return null
        fun d(k: String) = (n[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
        val kcal = d("energy-kcal_100g") ?: d("energy_100g")?.div(4.184) ?: return null
        val name = str("product_name_hu") ?: str("product_name") ?: return null
        val brand = str("brands")?.substringBefore(',')?.trim()
        fun r(x: Double?) = hu.runnerapp.core.rnd((x ?: 0.0).coerceIn(0.0, 1000.0), 2)
        return Food(name = if (brand != null && brand.lowercase() !in name.lowercase()) "$name ($brand)" else name, category = "bolti termék", kcal_100g = r(kcal), protein_100g = r(d("proteins_100g")), carbs_100g = r(d("carbohydrates_100g")), fat_100g = r(d("fat_100g")),
            fiber_100g = r(d("fiber_100g")), salt_100g = r(d("salt_100g")), barcode = str("code"), source = "OFF", default_portion_g = str("serving_quantity")?.toDoubleOrNull()?.takeIf { it > 0 } ?: 100.0, allowed = 1)
    }

    private suspend fun get(url: okhttp3.HttpUrl): JsonObject? = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).header("User-Agent", "RunnerAPP/1.0 (Android)").build()).execute().use { r ->
            if (r.code == 404) return@use null
            if (!r.isSuccessful) throw IOException(if (r.code == 429) "Túl sok keresés, várj egy percet." else "Az Open Food Facts most nem válaszol (${r.code}).")
            Json.parseToJsonElement(r.body!!.string()) as? JsonObject
        }
    }

    suspend fun barcode(code: String): Food? = (get("$BASE/api/v2/product/${code.filter { it.isDigit() }}.json?fields=$FIELDS".toHttpUrl())?.get("product") as? JsonObject)?.let { parse(it) }

    suspend fun search(q: String): List<Food> = (get("$BASE/cgi/search.pl".toHttpUrl().newBuilder().addQueryParameter("search_terms", q).addQueryParameter("search_simple", "1").addQueryParameter("action", "process")
        .addQueryParameter("json", "1").addQueryParameter("page_size", "25").addQueryParameter("fields", FIELDS).build())?.get("products") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::parse) }
}
