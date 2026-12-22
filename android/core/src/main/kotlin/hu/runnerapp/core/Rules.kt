package hu.runnerapp.core

import kotlin.math.abs

/** A közös szabálymotor: a shared/coach/rules.json szabályait értékeli ki tényekre. A nyelvtan leírása a Python-oldalon (rules.py). */
object Rules {
    val all: List<Obj> = Conf.resource("rules.json").list("rules")
    private val TOKEN = Regex("\\s*(?:(\\d+(?:\\.\\d+)?)|'([^']*)'|([\\p{L}_][\\p{L}\\p{N}_]*(?:\\.[\\p{L}\\p{N}_]+)*)|(==|!=|<=|>=|[-+*/()<>,]))")
    private val FIELD = Regex("\\{([^{}|]+)(?:\\|([^{}]*))?\\}")
    private val OPTIONAL = Regex("\\[\\[(.*?)\\]\\]")
    private val ORDER = mapOf("alert" to 0, "warn" to 1, "good" to 1, "info" to 1)
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Node>()
    private val MONTHS = listOf("jan.", "febr.", "márc.", "ápr.", "máj.", "jún.", "júl.", "aug.", "szept.", "okt.", "nov.", "dec.")
    private val DAYS = listOf("hétfő", "kedd", "szerda", "csütörtök", "péntek", "szombat", "vasárnap")

    sealed interface Node
    private class Const(val x: Any) : Node
    private class Path(val p: List<String>) : Node
    private class Call(val f: String, val a: List<Node>) : Node
    private class Op(val op: String, val a: Node, val b: Node) : Node
    private class Not(val a: Node) : Node

    private class Tok(val kind: Char, val s: String)

    private class Parser(val src: String) {
        val toks = mutableListOf<Tok>()
        var pos = 0

        init {
            val end = src.trimEnd().length
            var i = 0
            while (i < end) {
                val m = TOKEN.matchAt(src, i) ?: throw IllegalArgumentException("hibás kifejezés: $src @$i")
                val g = m.groups
                toks += when { g[1] != null -> Tok('n', g[1]!!.value); g[2] != null -> Tok('s', g[2]!!.value); g[3] != null -> Tok('i', g[3]!!.value); else -> Tok('y', g[4]!!.value) }
                i = m.range.last + 1
            }
        }

        fun peek(vararg v: String) = toks.getOrNull(pos)?.let { it.kind in "yi" && it.s in v } == true
        fun take(): Tok { require(pos < toks.size) { "csonka kifejezés: $src" }; return toks[pos++] }
        fun close() = take().let { require(it.kind == 'y' && it.s == ")") { "hiányzó zárójel: $src" } }
        fun binary(sub: () -> Node, vararg ops: String): Node {
            var a = sub()
            while (peek(*ops)) { val op = take().s; a = Op(op, a, sub()) }
            return a
        }
        fun expr(): Node = binary({ binary(::negation, "and") }, "or")
        fun negation(): Node = if (peek("not")) { take(); Not(negation()) } else binary(::add, "==", "!=", "<=", ">=", "<", ">")
        fun add(): Node = binary({ binary(::primary, "*", "/") }, "+", "-")
        fun primary(): Node {
            val t = take()
            return when {
                t.kind == 'n' -> Const(t.s.toDouble())
                t.kind == 's' -> Const(t.s)
                t.kind == 'y' && t.s == "(" -> expr().also { close() }
                t.kind == 'y' && t.s == "-" -> Op("-", Const(0.0), primary())
                t.kind != 'i' -> throw IllegalArgumentException("hibás kifejezés: $src")
                !peek("(") -> Path(t.s.split("."))
                else -> {
                    take()
                    val args = mutableListOf(expr())
                    while (peek(",")) { take(); args += expr() }
                    close()
                    Call(t.s, args)
                }
            }
        }
    }

    fun parse(src: String): Node = cache.getOrPut(src) { Parser(src).run { expr().also { require(pos == toks.size) { "fölösleges rész: $src" } } } }

    fun truthy(x: Any?): Boolean = when (x) {
        null, false, "" -> false
        is Number -> x.toDouble() != 0.0
        is Collection<*> -> x.isNotEmpty()
        is Map<*, *> -> x.isNotEmpty()
        else -> true
    }

    fun lookup(facts: Any?, path: List<String>): Any? {
        var x = facts
        for (p in path) x = when (x) { is Map<*, *> -> x[p]; is List<*> -> p.toIntOrNull()?.let { (x as List<*>).getOrNull(it) }; else -> null } ?: return null
        return x
    }

    private fun same(a: Any, b: Any) = if (a is Double && b is Double) a.compareTo(b) == 0 || a == b || (a == 0.0 && abs(b) == 0.0) else a == b

    fun ev(t: Node, f: Obj): Any? = when (t) {
        is Const -> t.x
        is Path -> lookup(f, t.p).let { if (it is Number) it.toDouble() else it }
        is Not -> !truthy(ev(t.a, f))
        is Call -> {
            val a = t.a.map { ev(it, f) }
            when {
                t.f == "has" -> a[0] != null
                t.f == "in" -> a[0] != null && a.drop(1).any { it != null && same(a[0]!!, it) }
                a.any { it == null } -> null
                t.f == "abs" -> abs(a[0] as Double)
                t.f == "min" -> a.minOf { it as Double }
                t.f == "max" -> a.maxOf { it as Double }
                t.f == "len" -> ((a[0] as? Collection<*>)?.size ?: (a[0] as? Map<*, *>)?.size ?: (a[0] as String).length).toDouble()
                else -> throw IllegalArgumentException("ismeretlen függvény: ${t.f}")
            }
        }
        is Op -> when (t.op) {
            "and" -> truthy(ev(t.a, f)) && truthy(ev(t.b, f))
            "or" -> truthy(ev(t.a, f)) || truthy(ev(t.b, f))
            else -> binary(t.op, ev(t.a, f), ev(t.b, f))
        }
    }

    private fun binary(op: String, a: Any?, b: Any?): Any? {
        if (op == "==" || op == "!=") return a != null && b != null && same(a, b) == (op == "==")
        val cmp = op in setOf("<", ">", "<=", ">=")
        if (a !is Double || b !is Double) return if (cmp) false else null
        return when (op) { "<" -> a < b; ">" -> a > b; "<=" -> a <= b; ">=" -> a >= b; "+" -> a + b; "-" -> a - b; "*" -> a * b; else -> if (b != 0.0) a / b else null }
    }

    fun check(src: String, f: Obj) = truthy(ev(parse(src), f))

    private fun cap(s: String) = s.take(1).uppercase() + s.drop(1)

    private fun fmt(x: Any?, f: String): String = when (x) {
        is List<*> -> x.joinToString(", ") { fmt(it, f) }
        is String -> when (f) {
            "type" -> Conf.runType(x).s("name")!!.let { it.take(1).lowercase() + it.drop(1) }
            "Type" -> Conf.runType(x).s("name")!!
            "date" -> day(x).let { "${MONTHS[it.monthValue - 1]} ${it.dayOfMonth}. (${DAYS[it.dayOfWeek.value - 1]})" }
            "cap" -> cap(x)
            else -> x
        }
        else -> (x as Number).toDouble().let { n ->
            when {
                f == "pace" -> pace(n)
                f == "clock" -> clock(n)
                f == "a0" || f == "A0" -> num(n, 0).let { s -> f.take(1) + (if (s[0] == '5' || s == "1" || (s[0] == '1' && s.length == 4)) "z " else " ") + s } // névelővel: a 2, az 5, az 1, az 1200
                f == "min" -> num(n / 60, 0)
                f == "hour" -> num(n / 60, 1)
                f == "tens" -> num(rint(n / 10) * 10.0, 0)
                f.startsWith("+") -> num(n, f.drop(1).toInt()).let { if (it[0] == '-' || it == "0") it else "+$it" }
                else -> num(n, if (f.isEmpty()) 1 else f.toInt())
            }
        }
    }

    /** Kitöltött sablon, vagy null, ha egy kötelező adat hiányzik. A [[…]] rész elmarad, ha nincs adata. */
    fun render(tpl: String, facts: Obj): String? {
        fun fill(s: String): String? {
            val out = StringBuilder()
            var i = 0
            for (m in FIELD.findAll(s)) {
                val x = ev(parse(m.groupValues[1]), facts)
                if (x == null || x is Boolean) return null
                out.append(s, i, m.range.first).append(fmt(x, m.groupValues[2]))
                i = m.range.last + 1
            }
            return out.append(s, i, s.length).toString()
        }
        val out = StringBuilder()
        var i = 0
        for (m in OPTIONAL.findAll(tpl)) {
            out.append(fill(tpl.substring(i, m.range.first)) ?: return null).append(fill(m.groupValues[1]).orEmpty())
            i = m.range.last + 1
        }
        return out.append(fill(tpl.substring(i)) ?: return null).toString()
    }

    /** Napról napra más változat, de ugyanarra a napra mindig ugyanaz – mindkét nyelvben azonosan. */
    private fun pick(v: List<String>, seed: Int, id: String): List<String> {
        val k = (seed + id.sumOf { it.code }).mod(v.size)
        return v.drop(k) + v.take(k)
    }

    private class Hit(val n: Int, val rule: Obj, val f: Finding)

    private fun words(s: String?) = s.orEmpty().split(" ").filter { it.isNotEmpty() }

    /** Az adott terület összes találata, fontosság szerint. A `main` jelöltek látszanak alapból. */
    fun run(scope: String, input: Obj, seed: Int = 0, skip: Set<String> = emptySet()): List<Finding> {
        val facts = input + ("cfg" to Conf.values())
        val found = mutableListOf<Hit>()
        for ((n, r) in all.withIndex()) {
            if (scope !in words(r.s("scope"))) continue
            val id = r.s("id")!!
            val items = r.str("each")?.let { (lookup(facts, it.split(".")) as? List<*>).orEmpty() } ?: listOf(null)
            for (x in items) {
                val f = if (x == null) facts else facts + ("it" to x)
                if (r.str("when")?.let { check(it, f) } == false) continue
                val text = pick((r["text"] as List<*>).map { it as String }, seed, id).firstNotNullOfOrNull { t -> render(t, f)?.takeIf { it.isNotEmpty() } } ?: continue
                val w = when (val y = r["why"]) { is Map<*, *> -> y[ev(parse(r.s("why_key")!!), f)] as? String ?: ""; else -> y as? String ?: "" } // a miért egy tény értékétől függhet
                val why = render(w, f)?.trim() ?: continue
                val at = r.str("at")?.let { lookup(f, it.split(".")) as? Map<*, *> }?.let { At((it["km"] as? Number)?.toDouble(), (it["from_s"] as Number).toDouble(), (it["to_s"] as Number).toDouble()) }
                val prio = when (val p = r["prio"]) { null -> 50.0; is Number -> p.toDouble(); else -> (ev(parse(p as String), f) as? Double) ?: 0.0 }
                found += Hit(n, r, Finding(id, r.s("severity")!!, text, why, r.s("section") ?: "improve", rint(prio), at, false, r.str("todo")?.let { render(it, f) }))
            }
        }
        val ids = found.map { it.f.rule }.toSet()
        val hits = found.filter { h -> words(h.rule.s("unless")).none { it in ids } }.filter { it.f.rule !in skip } // a nemrég elhangzott is kizárja, amit cáfolna
            .sortedWith(compareBy({ ORDER.getValue(it.f.severity) }, { -it.f.prio }, { it.n }))
        val ranked = hits.filter { it.f.section == "good" || it.f.section == "improve" }
        val top = ranked.take(Conf.n("show_top")).toMutableList()
        for (sec in listOf("good", "improve")) { // a jót is, a javítanivalót is lássa
            val h = ranked.firstOrNull { it.f.section == sec }
            if (h != null && h !in top && top.size > 1 && top.last().f.severity != "alert") top[top.size - 1] = h
        }
        for ((s, n) in listOf("week" to 1, "food" to 1, "next" to 2)) top += hits.filter { it.f.section == s }.take(n)
        return hits.map { if (it in top) it.f.copy(main = true) else it.f }
    }

    class Split(val title: String, val numbers: List<Fact>, val findings: List<Finding>)

    /** A cím és a számok is szabályok, csak más helyre kerülnek. */
    fun split(hits: List<Finding>) = Split(hits.firstOrNull { it.section == "title" }?.text.orEmpty(), hits.filter { it.section == "numbers" }.map { Fact(it.text, it.why, it.at) },
        hits.filter { it.section != "title" && it.section != "numbers" })
}
