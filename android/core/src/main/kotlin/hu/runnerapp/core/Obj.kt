package hu.runnerapp.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.encodeToJsonElement

/** A tények és a beállítások szótárak, mert a szabályok név szerint hivatkoznak rájuk. Minden szám Double. */
typealias Obj = Map<String, Any?>

fun JsonElement.plain(): Any? = when (this) {
    is JsonNull -> null
    is JsonObject -> mapValues { it.value.plain() }
    is JsonArray -> map { it.plain() }
    is JsonPrimitive -> if (isString) content else booleanOrNull ?: content.toDouble()
}

fun toJson(x: Any?): JsonElement = when (x) {
    null -> JsonNull
    is JsonElement -> x
    is Map<*, *> -> JsonObject(x.entries.associate { it.key.toString() to toJson(it.value) })
    is List<*> -> JsonArray(x.map(::toJson))
    is Boolean -> JsonPrimitive(x)
    is Number -> JsonPrimitive(x)
    else -> JsonPrimitive(x.toString())
}

@Suppress("UNCHECKED_CAST")
fun JsonElement.obj(): Obj = plain() as Obj

inline fun <reified T> T.toObj(): Obj = CoreJson.encodeToJsonElement(this).obj()

fun Obj.d(k: String): Double? = (this[k] as? Number)?.toDouble()
/** A 0 is hiányzó adatnak számít. */
fun Obj.nz(k: String): Double? = d(k)?.takeIf { it != 0.0 }
fun Obj.s(k: String): String? = this[k] as? String
/** Nem üres szöveg. */
fun Obj.str(k: String): String? = s(k)?.takeIf { it.isNotEmpty() }
@Suppress("UNCHECKED_CAST")
fun Obj.o(k: String): Obj? = (this[k] as? Obj)?.takeIf { it.isNotEmpty() }
@Suppress("UNCHECKED_CAST")
fun Obj.list(k: String): List<Obj> = (this[k] as? List<*>)?.filterIsInstance<Map<*, *>>().orEmpty() as List<Obj>
fun Obj.nums(k: String): List<Double>? = (this[k] as? List<*>)?.map { (it as? Number)?.toDouble() ?: 0.0 }?.takeIf { it.isNotEmpty() }
fun Obj.b(k: String): Boolean = Rules.truthy(this[k])
