package com.hapiptube.app.data.connectors

import org.json.JSONArray
import org.json.JSONObject

/** Bump when the recipe language gains operations; a connector that needs a newer engine asks for an APK update. */
const val ENGINE_VERSION = 1

enum class ConnectorOrigin { BUNDLED, UPDATED }

/**
 * One platform's extraction recipe, parsed from a signed JSON file. A connector is DATA: it can only describe
 * steps from the engine's fixed vocabulary (http / rematch / extract / json / transform). It never contains code.
 */
class Connector(
    val id: String,
    val version: Int,
    val engine: Int,
    val displayName: String,
    /** Host suffixes this connector handles ("x.com" also matches www.x.com). */
    val hosts: List<String>,
    /** Every request and every media link the recipe produces must be on one of these hosts (suffix match). */
    val allowedHosts: List<String>,
    val match: Regex,
    /** Names for the capture groups of [match], in order (group 1 -> groupNames[0]). Named groups are avoided: Android < 8 lacks them. */
    val groupNames: List<String>,
    val steps: JSONArray,
    val result: JSONObject,
    val origin: ConnectorOrigin
) {
    fun handles(url: String): Boolean {
        val host = try { java.net.URI(url.trim()).host?.lowercase() } catch (e: Exception) { null } ?: return false
        return hosts.any { host == it || host.endsWith(".$it") } && match.containsMatchIn(url)
    }

    fun isHostAllowed(host: String): Boolean {
        val h = host.lowercase()
        return allowedHosts.any { h == it || h.endsWith(".$it") }
    }

    companion object {
        /** @throws IllegalArgumentException when the file is not a well-formed connector. */
        fun parse(bytes: ByteArray, origin: ConnectorOrigin): Connector {
            val o = JSONObject(String(bytes, Charsets.UTF_8))
            fun strings(key: String): List<String> {
                val a = o.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).map { a.getString(it) }
            }
            val id = o.getString("id")
            require(Regex("[a-z0-9_]{1,32}").matches(id)) { "bad id" }
            val hosts = strings("hosts")
            val allowed = strings("allowedHosts")
            require(hosts.isNotEmpty() && allowed.isNotEmpty()) { "hosts/allowedHosts required" }
            return Connector(
                id = id,
                version = o.getInt("version"),
                engine = o.optInt("engine", 1),
                displayName = o.getString("displayName"),
                hosts = hosts.map { it.lowercase() },
                allowedHosts = allowed.map { it.lowercase() },
                match = Regex(o.getString("match")),
                groupNames = strings("groups"),
                steps = o.getJSONArray("steps"),
                result = o.getJSONObject("result"),
                origin = origin
            )
        }
    }
}
