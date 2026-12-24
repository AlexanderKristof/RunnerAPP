package hu.runnerapp.core

import kotlin.math.abs

/** Küszöbök és listák: shared/coach/config.json + a felhasználó felülírásai. A mag minden része innen olvas, számot nem éget be. */
object Conf {
    private class State(val values: Map<String, Double>, val lists: Map<String, List<Obj>>)

    val spec: Obj = resource("config.json")
    val specValues: Map<String, Obj> = table(spec["values"])
    val specLists: Map<String, Obj> = table(spec["lists"])
    @Volatile private var state = build(null)

    /** A választható színvilágok (themes.json). */
    @Suppress("UNCHECKED_CAST")
    fun themes(): List<Obj> = CoreJson.parseToJsonElement(Conf::class.java.getResourceAsStream("/coach/themes.json")!!.use { it.readBytes().decodeToString() }).plain() as List<Obj>

    internal fun resource(name: String): Obj =
        CoreJson.parseToJsonElement(Conf::class.java.getResourceAsStream("/coach/$name")!!.use { it.readBytes().decodeToString() }).obj()

    @Suppress("UNCHECKED_CAST")
    private fun table(x: Any?) = x as Map<String, Obj>

    private fun number(x: Any?): Double? = (x as? Number)?.toDouble()?.takeIf { !it.isNaN() && abs(it) < 1e12 }

    /** Hibás vagy hiányos sorból használható sor: az alapérték tölti ki. A zárolt (beépített) elemek nem tűnhetnek el. */
    fun cleanItems(name: String, items: Any?): List<Obj> {
        val sp = specLists.getValue(name)
        val base = sp.list("items").associateBy { it.s("code") }
        val seen = mutableSetOf<String>()
        val out = mutableListOf<Obj>()
        for (i in (items as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()) {
            val code = i["code"] as? String ?: continue
            if (code.isEmpty() || (sp.b("fixed") && code !in base) || !seen.add(code)) continue
            val d = LinkedHashMap(base[code] ?: sp.o("new") ?: emptyMap())
            for (f in sp.list("fields")) {
                val k = f.s("key")!!
                val v = i[k]
                val type = f.s("type")
                if (type == "num" || type == "flag") number(v)?.takeIf { it >= -1000 }?.let { d[k] = if (type == "num") it else if (it != 0.0) 1.0 else 0.0 }
                else if (v is String && (v.isNotBlank() || k != "name") && (type != "choice" || v in f["options"] as List<*>)) d[k] = v.trim()
            }
            out += d + ("code" to code)
        }
        return out + sp.list("items").filter { it.b("locked") && it.s("code") !in seen }
    }

    private fun build(o: Obj?): State {
        val vals = o?.get("values") as? Map<*, *> ?: emptyMap<Any, Any>()
        val lists = o?.get("lists") as? Map<*, *> ?: emptyMap<Any, Any>()
        return State(
            specValues.mapValues { (k, s) -> number(vals[k])?.let { minOf(s.d("max")!!, maxOf(s.d("min")!!, it)) } ?: s.d("value")!! },
            specLists.mapValues { (k, s) -> (if (k in lists) cleanItems(k, lists[k]) else emptyList()).ifEmpty { s.list("items") } },
        )
    }

    /** overrides: {"values": {kulcs: szám}, "lists": {név: [elemek]}}. Ismeretlen kulcsot kihagy, a számot a megengedett sávba szorítja. */
    fun apply(overrides: Obj? = null) { state = build(overrides) }

    fun v(key: String): Double = state.values.getValue(key)
    fun n(key: String): Int = v(key).toInt()
    fun values(): Map<String, Double> = state.values
    fun items(name: String): List<Obj> = state.lists.getValue(name)
    fun find(name: String, code: String): Obj? = items(name).firstOrNull { it.s("code") == code }

    /** Ismeretlen (pl. törölt saját) típus: könnyű futásként viselkedik. */
    fun runType(code: String): Obj = find("run_types", code) ?: (find("run_types", "EASY")!! + mapOf("code" to code, "name" to "Futás"))
    fun isWalk(code: String) = runType(code).b("walk")

    /** run, treadmill, walk, bike vagy swim */
    fun sport(code: String): String = runType(code).let { if (it.b("walk")) "walk" else it.s("sport") ?: "run" }

    /** Kinti futás vagy futópad: csak ez számít a futások átlagaiba, rekordjaiba és a tervbe. */
    fun isRun(code: String) = sport(code).let { it == "run" || it == "treadmill" }
    fun goal(code: String): Obj = find("goals", code) ?: find("goals", "fitness")!!
}
