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
        private val RETRY_STATUS = setOf(406, 407, 429, 490, 500, 502, 503, 504)
        const val STREAM_REFERER = "https://sportslive.wine"
        private val JSON_MEDIA = "application/json".toMediaType()
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        // OkHttp throws on a 407 response when no proxy is set; rewrite it so we can
        // read the body and log it instead of crashing the request.
        .addNetworkInterceptor { chain ->
            val resp = chain.proceed(chain.request())
            if (resp.code == 407) resp.newBuilder().code(490).header("X-Orig-407", "1").build()
            else resp
        }
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val profile = Signing.generateClientInfoAndUa()
    private val userAgent = profile.first
    private val clientInfo = profile.second
    private val spoofedIp = Signing.randomSpoofedIp()

    @Volatile private var token: String? = null
    @Volatile private var activeIdx = 0

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private var profileLogged = false
    private suspend fun ensureSession(): String {
        token?.let { return it }
        if (!profileLogged) {
            profileLogged = true
            OperationLog.add(LogLevel.INFO, "device profile", "UA: $userAgent\nX-Forwarded-For: $spoofedIp")
        }
        OperationLog.add(LogLevel.INFO, "visitor-login…", "")
        val resp = requestHosts("POST", "/wefeed-mobile-bff/user-api/visitor-login", "{}", null)
        val t = resp.pick("token")?.jsonPrimitive?.contentOrNull
            ?: resp.obj("data")?.pick("token")?.jsonPrimitive?.contentOrNull
        if (t.isNullOrBlank()) {
            OperationLog.add(LogLevel.ERROR, "no token in visitor-login response", "")
            throw Exception("visitor-login returned no token")
        }
        token = t
        OperationLog.add(LogLevel.INFO, "session ok", "token: ${t.take(12)}…")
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
        val pathOnly = pathAndQuery.substringBefore('?')
        for (i in HOST_POOL.indices) {
            val idx = (start + i) % HOST_POOL.size
            val host = HOST_POOL[idx]
            val url = host + pathAndQuery
            val headers = Signing.buildSignedHeaders(method, url, body, authToken, userAgent, clientInfo, spoofedIp)
            val rb = Request.Builder().url(url)
            for ((k, v) in headers) rb.header(k, v)
            // IMPORTANT: send as bytes, not String — String.toRequestBody appends
            // "; charset=utf-8" to Content-Type, which breaks the signature ("application/json").
            if (method == "POST") rb.post((body ?: "").toByteArray().toRequestBody(JSON_MEDIA)) else rb.get()
            val t0 = System.currentTimeMillis()
            OperationLog.add(LogLevel.REQ, "$method $pathOnly", "host: ${host.removePrefix("https://")}" +
                (if (authToken != null) "  (auth)" else "  (no-auth)"))
            try {
                http.newCall(rb.build()).execute().use { resp ->
                    val code = resp.code
                    val was407 = resp.header("X-Orig-407") != null
                    val ms = System.currentTimeMillis() - t0
                    val text = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                    val codeShown = if (was407) "407" else code.toString()
                    if (code in 300..399 || code in RETRY_STATUS) {
                        activeIdx = (idx + 1) % HOST_POOL.size
                        OperationLog.add(LogLevel.WARN, "← $codeShown ${host.removePrefix("https://")} (${ms}ms, retry)",
                            snippet(text))
                        lastErr = ApiStatusException(code)
                        return@use
                    }
                    if (code == 401 || code == 403) {
                        OperationLog.add(LogLevel.WARN, "← $code ${host.removePrefix("https://")} (auth)", snippet(text))
                        throw ApiStatusException(code)
                    }
                    activeIdx = idx
                    val parsed = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                    if (parsed == null) {
                        OperationLog.add(LogLevel.ERROR, "← $code bad JSON ${host.removePrefix("https://")} (${ms}ms)", snippet(text))
                        lastErr = Exception("bad JSON from $host")
                        return@use
                    }
                    val apiCode = parsed["code"]?.let { (it as? JsonPrimitive)?.content } ?: "?"
                    OperationLog.add(LogLevel.RESP, "← $code ${host.removePrefix("https://")} (${ms}ms, api code=$apiCode)",
                        snippet(text))
                    return@withContext parsed
                }
            } catch (e: ApiStatusException) {
                if (e.code == 401 || e.code == 403) throw e
                lastErr = e
            } catch (e: Exception) {
                OperationLog.add(LogLevel.ERROR, "✗ ${host.removePrefix("https://")}", "${e.javaClass.simpleName}: ${e.message}")
                lastErr = e
            }
        }
        OperationLog.add(LogLevel.ERROR, "all hosts failed: $pathOnly", lastErr?.message ?: "")
        throw lastErr ?: Exception("all hosts failed")
    }

    private fun snippet(text: String): String =
        if (text.length > 600) text.take(600) + "…(${text.length} bytes)" else text

    // --- public API ---

    suspend fun search(query: String, page: Int = 1): List<SearchItem> {
        val payload = buildJsonObject {
            put("keyword", query); put("page", page); put("perPage", 15); put("subjectType", 0)
        }.toString()
        OperationLog.add(LogLevel.INFO, "search: \"$query\"", "")
        val resp = request("POST", "/wefeed-mobile-bff/subject-api/search/v2", payload)
        val data = resp.obj("data") ?: resp

        // Response shape: data.results[] -> each topic has subjects[]. Flatten them.
        val subjects = ArrayList<JsonObject>()
        data.arr("results")?.forEach { el ->
            val o = el as? JsonObject ?: return@forEach
            val subs = o.arr("subjects")
            if (subs != null) subs.forEach { s -> (s as? JsonObject)?.let { subjects.add(it) } }
            else if (o.containsKey("subjectId")) subjects.add(o)
        }
        if (subjects.isEmpty()) {
            (data.arr("items") ?: data.arr("subjects") ?: data.arr("list"))?.forEach { s ->
                (s as? JsonObject)?.let { subjects.add(it) }
            }
        }
        if (subjects.isEmpty()) {
            OperationLog.add(LogLevel.WARN, "search: no subjects parsed", "data keys: ${data.keys.joinToString()}")
            return emptyList()
        }
        OperationLog.add(LogLevel.INFO, "search: ${subjects.size} titles", "")
        return subjects.mapNotNull { toItem(it) }.distinctBy { it.subjectId }
    }

    private fun toItem(o: JsonObject): SearchItem? {
        val id = o.pick("subjectId", "id")?.primContent() ?: return null
        return SearchItem(
            subjectId = id,
            subjectType = o.pick("subjectType", "stype")?.primContent()?.toIntOrNull() ?: 1,
            title = o.pick("title", "name")?.primContent() ?: "Untitled",
            cover = extractImage(o.pick("cover", "poster", "image")),
            year = o.pick("year", "releaseDate")?.primContent()?.take(4),
            rating = o.pick("imdbRatingValue", "rating")?.primContent(),
            description = o.pick("description")?.primContent(),
            genre = o.pick("genre", "genres")?.primContent()
        )
    }

    /** Home feed ("شاهد اليوم") via tab-operating. Shape varies, so we recursively
     *  collect every subject object we can find. */
    suspend fun home(): List<SearchItem> {
        OperationLog.add(LogLevel.INFO, "home (tab-operating)…", "")
        val resp = request("GET", "/wefeed-mobile-bff/tab-operating?page=1&tabId=&version=", null)
        val found = LinkedHashMap<String, SearchItem>()
        collectSubjects(resp) { toItem(it)?.let { s -> found.putIfAbsent(s.subjectId, s) } }
        OperationLog.add(LogLevel.INFO, "home: ${found.size} titles", "")
        return found.values.take(180)
    }

    /** Full details for the details screen: synopsis, genre, cast, related. Best-effort shapes. */
    suspend fun getDetails(item: SearchItem): DetailsInfo {
        val resp = request("GET", "/wefeed-mobile-bff/subject-api/get?subjectId=${enc(item.subjectId)}", null)
        val d = resp.obj("data") ?: resp
        val genre = d.pick("genre", "genres")?.primContent()
        val duration = d.pick("duration", "durationText", "runtime")?.primContent()?.ifBlank { null }
        val desc = (d.pick("description", "intro", "summary")?.primContent()?.ifBlank { null }) ?: item.description
        val backdrop = extractImage(d.pick("cover", "backdrop", "banner", "stills")) ?: item.cover

        // cast: find an array of {name/stageName/actorName + avatar/cover/image}
        val cast = ArrayList<CastMember>()
        collectCast(d) { cast.add(it) }

        // related: any subject objects in the response other than this one
        val related = LinkedHashMap<String, SearchItem>()
        collectSubjects(d) { toItem(it)?.let { s -> if (s.subjectId != item.subjectId) related.putIfAbsent(s.subjectId, s) } }

        OperationLog.add(LogLevel.INFO, "details: ${item.title}",
            "genre=$genre dur=$duration cast=${cast.size} related=${related.size}")
        return DetailsInfo(item, backdrop, duration, genre, desc, cast.distinctBy { it.name }.take(12), related.values.take(12))
    }

    private fun collectCast(el: JsonElement, out: (CastMember) -> Unit) {
        when (el) {
            is JsonObject -> {
                val name = el.pick("stageName", "actorName", "name", "nickName")?.primContent()
                val looksLikeCast = name != null && (el.containsKey("avatar") || el.containsKey("staffId") ||
                    el.containsKey("character") || el.containsKey("role") || el.containsKey("actorId"))
                if (looksLikeCast && name != null) out(CastMember(name, extractImage(el.pick("avatar", "cover", "image", "photo"))))
                el.values.forEach { collectCast(it, out) }
            }
            is JsonArray -> el.forEach { collectCast(it, out) }
            else -> {}
        }
    }

    /** season-info -> list of seasons with their episode numbers (best-effort). */
    suspend fun seasons(subjectId: String): List<SeasonInfo> {
        val path = "/wefeed-mobile-bff/subject-api/season-info?subjectId=${enc(subjectId)}"
        val resp = request("GET", path, null)
        val bySeason = sortedMapOf<Int, MutableSet<Int>>()
        collectSeasonEpisodes(resp) { se, ep -> bySeason.getOrPut(se) { sortedSetOf() }.add(ep) }
        val list = bySeason.map { (se, eps) -> SeasonInfo(se, eps.toList()) }
        OperationLog.add(LogLevel.INFO, "seasons: ${list.size} seasons", list.joinToString { "s${it.season}:${it.episodes.size}ep" })
        return list
    }

    // recursively walk JSON collecting subject-like objects
    private fun collectSubjects(el: JsonElement, out: (JsonObject) -> Unit) {
        when (el) {
            is JsonObject -> {
                if (el.containsKey("subjectId") && (el.containsKey("title") || el.containsKey("name"))) out(el)
                el.values.forEach { collectSubjects(it, out) }
            }
            is JsonArray -> el.forEach { collectSubjects(it, out) }
            else -> {}
        }
    }

    // recursively collect (season, episode) pairs
    private fun collectSeasonEpisodes(el: JsonElement, out: (Int, Int) -> Unit) {
        when (el) {
            is JsonObject -> {
                val se = el.pick("se", "season", "seasonNum")?.primContent()?.toIntOrNull()
                val ep = el.pick("ep", "episode", "episodeNum")?.primContent()?.toIntOrNull()
                if (se != null && ep != null) out(se, ep)
                // season with maxEp/allEp count
                if (se != null && ep == null) {
                    val maxEp = el.pick("maxEp", "allEp", "episodeCount", "total", "epCount")?.primContent()?.toIntOrNull()
                    if (maxEp != null && maxEp > 0) for (i in 1..maxEp) out(se, i)
                }
                el.values.forEach { collectSeasonEpisodes(it, out) }
            }
            is JsonArray -> el.forEach { collectSeasonEpisodes(it, out) }
            else -> {}
        }
    }

    // cover can be a plain URL string or an object {url, width, ...}
    private fun extractImage(el: JsonElement?): String? = when (el) {
        is JsonObject -> el["url"]?.primContent()
        is JsonPrimitive -> el.contentOrNull
        else -> null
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
        }.sortedWith(
            // DASH first (adaptive, more reliable here), then by resolution desc
            compareByDescending<StreamOption> { it.isDash }
                .thenByDescending { it.resolutionLabel.removeSuffix("p").toIntOrNull() ?: 0 }
        )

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
