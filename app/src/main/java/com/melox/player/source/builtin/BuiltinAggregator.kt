package com.melox.player.source.builtin

import com.melox.player.source.RemoteTrack
import com.melox.player.source.SourceKind
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Host-side fallback online search aggregator.
 *
 * The imported LX-style JS sources only resolve a stream URL once a descriptor is supplied; in
 * LX this descriptor comes from the app's built-in platform search. Most third-party aggregator
 * backends behind the bundled scripts are intermittently offline, so this module keeps the online
 * search usable by querying the currently reachable aggregator endpoints directly and returning
 * already-resolved playable direct URLs ([SourceKind.DIRECT_URL]).
 *
 * The endpoints below are the same public aggregators the imported v9.3 script relies on; they
 * are treated as a best-effort fallback and never override a working imported script source.
 */
object BuiltinAggregator {

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"

    private const val NETEASE_ENDPOINT = "https://oiapi.net/api/Music_163"
    private const val KUWO_ENDPOINT = "https://oiapi.net/api/Kuwo"

    private const val CONNECT_TIMEOUT = 8000
    private const val READ_TIMEOUT = 8000

    /** Searches all reachable built-in endpoints concurrently and merges playable results. */
    suspend fun search(keyword: String): List<RemoteTrack> = coroutineScope {
        val netease = async { runCatching { searchNetease(keyword) }.getOrElse { emptyList() } }
        val kuwo = async { runCatching { searchKuwo(keyword) }.getOrElse { emptyList() } }
        netease.await() + kuwo.await()
    }

    private fun searchNetease(keyword: String): List<RemoteTrack> {
        val url = buildUrl(NETEASE_ENDPOINT, mapOf("name" to keyword))
        val body = httpGet(url) ?: return emptyList()
        val root = JSONObject(body)
        if (root.optInt("code", -1) != 0) return emptyList()
        val items = root.optJSONObject("data")?.optJSONArray("items") ?: return emptyList()
        val results = mutableListOf<RemoteTrack>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val streamUrl = item.optString("url").trim()
            if (!streamUrl.startsWith("http")) continue
            val singers = joinNames(item.optJSONArray("singers"))
            val id = item.opt("id")?.toString().orEmpty()
            results.add(
                RemoteTrack(
                    sourceId = "builtin-163",
                    remoteKey = id.ifBlank { streamUrl },
                    title = item.optString("name").ifBlank { "Unknown" },
                    artist = singers.ifBlank { null },
                    album = null,
                    durationMs = 0L,
                    streamUrl = streamUrl,
                    artworkUrl = item.optString("picurl").ifBlank { null },
                    sourceKind = SourceKind.DIRECT_URL,
                )
            )
        }
        return results
    }

    private fun searchKuwo(keyword: String): List<RemoteTrack> {
        val url = buildUrl(KUWO_ENDPOINT, mapOf("msg" to keyword, "n" to "1", "br" to "7"))
        val body = httpGet(url) ?: return emptyList()
        val root = JSONObject(body)
        val data = root.optJSONObject("data")
        var streamUrl = data?.optString("url")?.trim().orEmpty()
        if (!streamUrl.startsWith("http")) {
            val message = root.optString("message")
            val match = Regex("音乐链接[：:]\\s*(\\S+)").find(message)
            streamUrl = match?.groupValues?.getOrNull(1).orEmpty()
        }
        if (!streamUrl.startsWith("http")) return emptyList()
        val timeSec = data?.opt("time")?.toString()?.toLongOrNull() ?: 0L
        val rid = data?.opt("rid")?.toString().orEmpty()
        val track = RemoteTrack(
            sourceId = "builtin-kw",
            remoteKey = rid.ifBlank { streamUrl },
            title = data?.optString("song").orEmpty().ifBlank { "Unknown" },
            artist = data?.optString("singer")?.ifBlank { null },
            album = data?.optString("album")?.ifBlank { null },
            durationMs = if (timeSec > 0) timeSec * 1000 else 0L,
            streamUrl = streamUrl,
            artworkUrl = data?.optString("picture")?.ifBlank { null },
            sourceKind = SourceKind.DIRECT_URL,
        )
        return listOf(track)
    }

    private fun joinNames(array: JSONArray?): String {
        if (array == null || array.length() == 0) return ""
        val names = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i)
            val name = obj?.optString("name") ?: array.optString(i)
            if (!name.isNullOrBlank()) names.add(name)
        }
        return names.joinToString(", ")
    }

    private fun buildUrl(base: String, params: Map<String, String>): String {
        val query = params.entries.joinToString("&") { (k, v) ->
            "$k=${URLEncoder.encode(v, StandardCharsets.UTF_8.name())}"
        }
        return if (base.contains("?")) "$base&$query" else "$base?$query"
    }

    private fun httpGet(startUrl: String): String? {
        var url = startUrl
        repeat(4) {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT
                readTimeout = READ_TIMEOUT
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            val status = connection.responseCode
            val text = if (status in 200..399) {
                connection.inputStream.use { it.readBytes().toString(StandardCharsets.UTF_8) }
            } else {
                connection.errorStream?.use { it.readBytes().toString(StandardCharsets.UTF_8) }.orEmpty()
            }
            if (status in 301..303 || status == 307 || status == 308) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) return text.takeIf { status in 200..399 }
                url = URL(URL(url), location).toString()
            } else {
                connection.disconnect()
                return text.takeIf { status in 200..399 }
            }
        }
        return null
    }
}
