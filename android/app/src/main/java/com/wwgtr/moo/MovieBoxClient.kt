package com.wwgtr.moo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Kotlin port of the MovieBox provider client (client.rs / mod.rs / adapt.rs).
 * Handles the signed session + host failover + the search / play-info / captions calls.
 */
class MovieBoxClient {

    companion object {
        private val HOST_POOL = listOf(
            "https://api6.aoneroom.com",
            "https://api5.aoneroom.com",
            "https://api4.aoneroom.com",
            "https://api4sg.aoneroom.com",
            "https://api3.aoneroom.com",
            "https://api6sg.aoneroom.com",
            "https://api.inmoviebox.com"
        )
        private val RETRY_STATUS = setOf(406, 407, 429, 500, 502, 503, 504)
        const val STREAM_REFERER = "https://sportslive.wine"
        private val JSON_MEDIA = "application/json".toMediaType()
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val profile = Signing.generateClientInfoAndUa()
    private val userAgent = profile.first
    private val clientInfo = profile.second
    private val spoofedIp = Signing.randomSpoofedIp()

    @Volatile private var token: String? = null
    @Volatile private var activeIdx = 0

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private suspend fun ensureSession(): String {
        token?.let { return it }
        val resp = requestHosts("POST", "/wefeed-mobile-bff/user-api/visitor-login", "{}", null)
        val t = resp.pick("token")?.jsonPrimitive?.contentOrNull
            ?: resp.obj("data")?.pick("token")?.jsonPrimitive?.contentOrNull
        require(!t.isNullOrBlank()) { "visitor-login returned no token" }
        token = t
        return t
    }

    private suspend fun request(method: String, pathAndQuery: String, body: String?): JsonObject {
        val t = ensureSession()
        return try {
            requestHosts(method, pathAndQuery, body, t)
        } catch (e: ApiStatusException) {
            if (e.code == 401 || e.code == 403) {
                token = null
                requestHosts(method, pathAndQuery, body, ensureSession())
            } else throw e
        }
    }

    class ApiStatusException(val code: Int) : Exception("API status $code")

    private suspend fun requestHosts(
        method: String, pathAndQuery: String, body: String?, authToken: String?
    ): JsonObject = withContext(Dispatchers.IO) {
        var lastErr: Exception? = null
        val start = activeIdx
        for (i in HOST_POOL.indices) {
            val idx = (start + i) % HOST_POOL.size
            val url = HOST_POOL[idx] + pathAndQuery
            val headers = Signing.buildSignedHeaders(method, url, body, authToken, userAgent, clientInfo, spoofedIp)
            val rb = Request.Builder().url(url)
            for ((k, v) in headers) rb.header(k, v)
            if (method == "POST") rb.post((body ?: "").toRequestBody(JSON_MEDIA)) else rb.get()
            try {
                http.newCall(rb.build()).execute().use { resp ->
                    val code = resp.code
                    if (code in 300..399 || code in RETRY_STATUS) {
                        activeIdx = (idx + 1) % HOST_POOL.size
                        lastErr = ApiStatusException(code)
                        return@use
                    }
                    if (code == 401 || code == 403) throw ApiStatusException(code)
                    val text = resp.body?.string().orEmpty()
                    activeIdx = idx
                    val parsed = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                        ?: throw Exception("bad JSON from $url")
                    return@withContext parsed
                }
            } catch (e: ApiStatusException) {
                if (e.code == 401 || e.code == 403) throw e
                lastErr = e
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw lastErr ?: Exception("all hosts failed")
    }

    // --- public API ---

    suspend fun search(query: String, page: Int = 1): List<SearchItem> {
        val payload = buildJsonObject {
            put("keyword", query); put("page", page); put("perPage", 15); put("subjectType", 0)
        }.toString()
        val resp = request("POST", "/wefeed-mobile-bff/subject-api/search/v2", payload)
        val data = resp.obj("data") ?: resp
        val arr = data.arr("items") ?: data.arr("results") ?: data.arr("subjects") ?: data.arr("list")
        ?: return emptyList()
        return arr.mapNotNull { it as? JsonObject }.mapNotNull { o ->
            val id = o.pick("subjectId", "id")?.primContent() ?: return@mapNotNull null
            SearchItem(
                subjectId = id,
                subjectType = o.pick("subjectType", "stype")?.primContent()?.toIntOrNull() ?: 1,
                title = o.pick("title", "name")?.primContent() ?: "Untitled",
                cover = o.pick("cover", "poster", "image")?.primContent()?.deepImage(),
                year = o.pick("year", "releaseDate")?.primContent(),
                rating = o.pick("imdbRatingValue", "rating")?.primContent(),
                description = o.pick("description")?.primContent()
            )
        }
    }

    suspend fun resolvePlay(item: SearchItem, season: Int = 0, episode: Int = 0): PlayResolved {
        val path = "/wefeed-mobile-bff/subject-api/play-info/v2?subjectId=${enc(item.subjectId)}&se=$season&ep=$episode"
        val resp = request("GET", path, null)
        val data = resp.obj("data") ?: resp
        val streamsArr = data.arr("streams") ?: emptyList()
        val streams = streamsArr.mapNotNull { it as? JsonObject }.mapNotNull { s ->
            val url = s.pick("url")?.primContent() ?: return@mapNotNull null
            if (!url.startsWith("http") || url.contains("notice.mp4")) return@mapNotNull null
            val signCookie = s.pick("signCookie")?.primContent().orEmpty()
            val format = s.pick("format")?.primContent() ?: "MP4"
            val res = s.pick("resolutions")?.primContent().orEmpty()
            val topRes = res.split(",").mapNotNull { it.trim().toIntOrNull() }.maxOrNull()
            val headers = buildMap {
                put("Referer", STREAM_REFERER)
                put("User-Agent", userAgent)
                if (signCookie.isNotBlank()) {
                    val clean = signCookie.trimEnd(';').split(";").map { it.trim() }.filter { it.isNotEmpty() }.joinToString("; ")
                    put("Cookie", clean)
                }
            }
            val isDash = url.contains(".mpd")
            StreamOption(
                url = url,
                resolutionLabel = if (topRes != null) "${topRes}p" else if (isDash) "Auto" else format,
                format = format,
                sizeBytes = s.pick("size")?.primContent()?.toLongOrNull(),
                headers = headers,
                isDash = isDash
            )
        }.sortedByDescending { it.resolutionLabel.removeSuffix("p").toIntOrNull() ?: 0 }

        // subtitles from the first stream's resourceId
        val resourceId = streamsArr.firstOrNull()?.let { (it as? JsonObject)?.pick("id")?.primContent() }
        val subs = if (resourceId != null) runCatching { extCaptions(item.subjectId, resourceId) }.getOrDefault(emptyList()) else emptyList()

        return PlayResolved(item.title, streams, subs)
    }

    private suspend fun extCaptions(subjectId: String, resourceId: String): List<SubtitleTrack> {
        val path = "/wefeed-mobile-bff/subject-api/get-ext-captions?subjectId=${enc(subjectId)}&resourceId=${enc(resourceId)}"
        val resp = request("GET", path, null)
        val caps = resp.arr("extCaptions") ?: resp.obj("data")?.arr("extCaptions") ?: return emptyList()
        return caps.mapNotNull { it as? JsonObject }.mapNotNull { c ->
            val url = c.pick("url")?.primContent() ?: return@mapNotNull null
            val lang = c.pick("lanName", "language", "lan")?.primContent() ?: "sub"
            SubtitleTrack(url, lang, c.pick("title", "name")?.primContent() ?: lang)
        }
    }
}

// --- small JSON helpers ---
private fun JsonObject.pick(vararg keys: String): JsonElement? {
    for (k in keys) this[k]?.let { if (it !is JsonNull) return it }
    return null
}
private fun JsonObject.obj(key: String): JsonObject? = (this[key] as? JsonObject)
private fun JsonObject.arr(key: String): JsonArray? = (this[key] as? JsonArray)
private fun JsonElement.primContent(): String? = (this as? JsonPrimitive)?.contentOrNull
private fun String.deepImage(): String = this
