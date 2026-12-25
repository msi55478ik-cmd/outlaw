package com.jarves.mh.outlaw.tool.fs

import com.jarves.mh.outlaw.tool.ToolOutcome
import org.json.JSONArray
import org.json.JSONObject

/**
 * A tool's own view of the model's raw argument JSON (contract: arguments stay text until the tool parses them).
 * Missing or mistyped fields read as null, so each tool answers a bad call as an error that names the expected shape.
 */
class Args private constructor(private val o: JSONObject) {
    fun str(key: String): String? = if (o.has(key) && !o.isNull(key)) o.opt(key)?.let { if (it is String) it else it.toString() } else null

    fun int(key: String): Int? {
        val v: Any? = o.opt(key)
        return when {
            v is Number -> v.toInt()
            v is String -> v.trim().toIntOrNull()
            else -> null
        }
    }

    fun long(key: String): Long? {
        val v: Any? = o.opt(key)
        return when {
            v is Number -> v.toLong()
            v is String -> v.trim().toLongOrNull()
            else -> null
        }
    }

    fun bool(key: String): Boolean? {
        val v: Any? = o.opt(key)
        return when {
            v is Boolean -> v
            v is String -> v.trim().lowercase().let { if (it == "true") true else if (it == "false") false else null }
            else -> null
        }
    }

    fun strList(key: String): List<String>? {
        val v: Any? = o.opt(key)
        return when {
            v is JSONArray -> (0 until v.length()).mapNotNull { i -> v.opt(i)?.takeIf { it != JSONObject.NULL }?.toString() }
            v is String -> listOf(v)
            else -> null
        }
    }

    fun intList(key: String): List<Int>? = (o.opt(key) as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { a.opt(it)?.toString()?.toIntOrNull() } }

    fun has(key: String): Boolean = o.has(key) && !o.isNull(key)

    companion object {
        /** Null when [json] is not a JSON object (the model sent text, an array or broken JSON). An empty string is {}. */
        fun parse(json: String): Args? {
            if (json.isBlank()) return Args(JSONObject())
            return runCatching { Args(JSONObject(json)) }.getOrNull()
        }
    }
}

/** The error a tool returns for unusable arguments: the model reads [expected] and retries with the right shape. */
fun badArgs(tool: String, problem: String, expected: String): ToolOutcome = ToolOutcome(
    content = "error: $problem. Expected arguments: $expected",
    summary = "$tool: invalid arguments",
    isError = true,
)

/** A plain tool error (not a refusal): the action failed and nothing was changed. */
fun toolError(tool: String, message: String): ToolOutcome = ToolOutcome(content = "error: $message", summary = "$tool: $message".take(160), isError = true)

/** JSON Schema text helper: an object schema with [props] (name → schema JSON) and [required] names. */
fun objectSchema(props: List<Pair<String, String>>, required: List<String> = emptyList()): String {
    val p = props.joinToString(",") { (name, schema) -> JSONObject.quote(name) + ":" + schema }
    val r = required.joinToString(",") { JSONObject.quote(it) }
    return """{"type":"object","properties":{$p},"required":[$r],"additionalProperties":false}"""
}

fun stringProp(description: String): String = """{"type":"string","description":${JSONObject.quote(description)}}"""
fun intProp(description: String): String = """{"type":"integer","description":${JSONObject.quote(description)}}"""
fun boolProp(description: String): String = """{"type":"boolean","description":${JSONObject.quote(description)}}"""
fun stringArrayProp(description: String): String = """{"type":"array","items":{"type":"string"},"description":${JSONObject.quote(description)}}"""
fun enumProp(description: String, values: List<String>): String =
    """{"type":"string","enum":[${values.joinToString(",") { JSONObject.quote(it) }}],"description":${JSONObject.quote(description)}}"""
