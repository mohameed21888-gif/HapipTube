package com.hapiptube.app.data.connectors

import org.json.JSONArray
import org.json.JSONObject

/**
 * Minimal path reader for connector recipes: `name`, `a.b`, `a[0].b`, `a["key.with.dots"]`.
 * Read-only and total: a missing step yields null, never an exception.
 */
object JsonPath {
    private val TOKEN = Regex("\\[\"([^\"]+)\"]|\\[(\\d+)]|([^.\\[\\]]+)")

    fun tokens(path: String): List<Any> = TOKEN.findAll(path).map { m ->
        m.groupValues[1].takeIf { it.isNotEmpty() } ?: m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: m.groupValues[3]
    }.toList()

    /** [root] is the variable map; the first token picks the variable. */
    fun read(vars: Map<String, Any?>, path: String): Any? {
        val t = tokens(path)
        if (t.isEmpty()) return null
        var cur: Any? = vars[t[0] as? String ?: return null]
        for (token in t.drop(1)) cur = step(cur, token)
        return cur
    }

    fun step(node: Any?, token: Any): Any? = when {
        node is JSONObject && token is String -> node.opt(token).takeUnless { it == JSONObject.NULL }
        node is JSONArray && token is Int -> node.opt(token).takeUnless { it == JSONObject.NULL }
        node is JSONObject && token is Int -> node.opt(token.toString()).takeUnless { it == JSONObject.NULL }
        else -> null
    }

    /** Text form used when a value is placed into a URL/title template. */
    fun asText(v: Any?): String? = when (v) {
        null -> null
        is String -> v
        is Number, is Boolean -> v.toString()
        else -> v.toString()
    }
}
