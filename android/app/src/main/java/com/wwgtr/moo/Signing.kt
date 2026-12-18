package com.wwgtr.moo

import android.util.Base64
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

/**
 * Faithful Kotlin port of MovieBox's request signing (src/providers/moviebox/crypto.rs).
 * The API rejects unsigned requests, so every byte here must match the Rust original.
 */
object Signing {

    // DEFAULT_SECRET_BYTES from crypto.rs (30 bytes).
    private val SECRET = hex("efa891974eecd3148df63aa611602defd101259ba521022c57ae0566bd8e")
    private const val CERT_SHA256 =
        "03d4b741632d136bc23e2de4c6adcdb7712f1980b619c183221801730bbd0410"
    private const val BUILD_TAG_SALT = "oneroom"
    private const val SIGNATURE_BODY_MAX_BYTES = 102_400

    private fun hex(s: String): ByteArray =
        ByteArray(s.length / 2) { ((s[it * 2].digitToInt(16) shl 4) or s[it * 2 + 1].digitToInt(16)).toByte() }

    private fun md5Hex(bytes: ByteArray): String {
        val d = MessageDigest.getInstance("MD5").digest(bytes)
        val sb = StringBuilder(d.size * 2)
        for (b in d) { val v = b.toInt() and 0xff; sb.append("0123456789abcdef"[v ushr 4]); sb.append("0123456789abcdef"[v and 0xf]) }
        return sb.toString()
    }

    private fun hmacMd5(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacMD5")
        mac.init(SecretKeySpec(key, "HmacMD5"))
        return mac.doFinal(data)
    }

    private fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    fun generateXClientToken(ts: Long): String {
        val tsStr = ts.toString()
        val reversed = tsStr.reversed()
        return "$tsStr,${md5Hex(reversed.toByteArray())}"
    }

    private fun buildTagStamp(tsMs: Long, randPart: Int): String =
        "${tsMs / 1000}${(tsMs % 1000).toString().padStart(3, '0')}000$randPart"

    fun generateXClientBuild(tsMs: Long): String {
        val stamp = buildTagStamp(tsMs, Random.nextInt(0, 1000))
        val hash = md5Hex(("$CERT_SHA256$BUILD_TAG_SALT$stamp").toByteArray())
        return "$stamp.$hash"
    }

    private fun sortedQueryString(url: String): String {
        val u = url.toHttpUrlOrNull() ?: return ""
        val names = u.queryParameterNames.sorted()
        val parts = ArrayList<String>()
        for (name in names) {
            for (value in u.queryParameterValues(name)) {
                parts.add("$name=${value ?: ""}")
            }
        }
        return parts.joinToString("&")
    }

    fun buildCanonicalString(
        method: String, accept: String?, contentType: String?,
        url: String, body: String?, timestampMs: Long
    ): String {
        val u = url.toHttpUrlOrNull()
        val canonicalUrl = if (u != null) {
            val q = sortedQueryString(url)
            if (q.isEmpty()) u.encodedPath else "${u.encodedPath}?$q"
        } else url

        var bodyHash = ""
        var bodyLength = ""
        if (body != null) {
            val bytes = body.toByteArray()
            bodyLength = bytes.size.toString()
            val truncated = if (bytes.size > SIGNATURE_BODY_MAX_BYTES) bytes.copyOf(SIGNATURE_BODY_MAX_BYTES) else bytes
            bodyHash = md5Hex(truncated)
        }
        return listOf(
            method.uppercase(), accept ?: "", contentType ?: "",
            bodyLength, timestampMs.toString(), bodyHash, canonicalUrl
        ).joinToString("\n")
    }

    fun generateXTrSignature(
        method: String, accept: String?, contentType: String?,
        url: String, body: String?, timestampMs: Long
    ): String {
        val canonical = buildCanonicalString(method, accept, contentType, url, body, timestampMs)
        val sig = b64(hmacMd5(SECRET, canonical.toByteArray()))
        return "$timestampMs|2|$sig"
    }

    /** Returns headers for a signed request. */
    fun buildSignedHeaders(
        method: String, url: String, body: String?, authToken: String?,
        userAgent: String, clientInfo: String, spoofedIp: String
    ): Map<String, String> {
        val ts = System.currentTimeMillis()
        val accept = "application/json"
        val contentType = "application/json"
        val clientToken = generateXClientToken(ts)
        val signature = generateXTrSignature(method, accept, contentType, url, body, ts)
        val buildTag = generateXClientBuild(ts)
        val info = clientInfoWithBuildTag(clientInfo, buildTag)

        val h = LinkedHashMap<String, String>()
        h["User-Agent"] = userAgent
        h["Accept"] = accept
        h["Content-Type"] = contentType
        h["Connection"] = "keep-alive"
        h["x-client-token"] = clientToken
        h["x-tr-signature"] = signature
        h["x-client-build"] = buildTag
        h["x-client-info"] = info
        h["x-client-status"] = "0"
        h["x-forwarded-for"] = spoofedIp
        if (authToken != null) h["Authorization"] = "Bearer $authToken"
        return h
    }

    private fun clientInfoWithBuildTag(clientInfo: String, tag: String): String {
        // inject "X-Client-Build": tag into the JSON object (string manipulation keeps key order close enough).
        return try {
            val trimmed = clientInfo.trimEnd()
            if (trimmed.endsWith("}")) {
                val head = trimmed.dropLast(1).trimEnd()
                val sep = if (head.endsWith("{")) "" else ","
                "$head$sep\"X-Client-Build\":\"$tag\"}"
            } else clientInfo
        } catch (e: Exception) { clientInfo }
    }

    // --- device profile (client_info + UA), mirrors generate_client_info_and_ua() ---
    fun generateClientInfoAndUa(): Pair<String, String> {
        val androidVersions = listOf(
            "9" to "PQ3A.190605.03081104",
            "10" to "QP1A.191005.007.A3",
            "11" to "RP1A.200720.011",
            "12" to "S1B.220414.015",
            "13" to "TQ2A.230405.003"
        )
        val redmi = listOf(
            "23078RKD5C" to "Redmi", "2201117TY" to "Redmi", "2201117TG" to "Redmi",
            "22101316G" to "Redmi", "21121210G" to "Redmi", "M2012K11AG" to "Redmi", "M2007J20CG" to "Redmi"
        )
        val versionCodes = listOf(50020117, 50020118, 50020119, 50020120, 50020121)
        val networks = listOf("NETWORK_WIFI", "NETWORK_MOBILE")
        val timezones = listOf("Asia/Kolkata", "Asia/Shanghai", "Asia/Tokyo", "America/New_York", "Europe/London")

        val a = androidVersions.random()
        val d = redmi.random()
        val vc = versionCodes.random()
        val net = networks.random()
        val tz = timezones.random()
        val gaid = randomUuid()
        val deviceId = randomHex(32)

        val ua = "com.community.oneroom/$vc (Linux; U; Android ${a.first}; en_US; ${d.first}; Build/${a.second}; Cronet/135.0.7012.3)"
        val clientInfo = """{"package_name":"com.community.oneroom","version_name":"4.0.01.0813.03","version_code":$vc,"os":"android","os_version":"${a.first}","install_ch":"ps","device_id":"$deviceId","install_store":"ps","gaid":"$gaid","brand":"${d.second}","model":"${d.first}","system_language":"en","net":"$net","region":"US","timezone":"$tz","sp_code":"40401","X-Play-Mode":"2"}"""
        return ua to clientInfo
    }

    private fun randomHex(len: Int): String {
        val sb = StringBuilder(len)
        repeat(len) { sb.append("0123456789abcdef"[Random.nextInt(0, 16)]) }
        return sb.toString()
    }
    private fun randomUuid(): String =
        "${randomHex(8)}-${randomHex(4)}-${randomHex(4)}-${randomHex(4)}-${randomHex(12)}"

    fun randomSpoofedIp(): String {
        // Indian-range-ish prefixes used by the original; a plausible public IP.
        val prefixes = listOf("103.", "106.", "117.", "122.", "152.", "157.", "182.", "223.")
        return "${prefixes.random()}${Random.nextInt(1,255)}.${Random.nextInt(0,256)}.${Random.nextInt(1,255)}"
    }
}
