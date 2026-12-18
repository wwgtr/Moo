package com.wwgtr.moo

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class WatchEntry(
    val subjectId: String,
    val title: String,
    val cover: String?,
    val subjectType: Int,
    val se: Int,
    val ep: Int,
    val posMs: Long,
    val durMs: Long,
    val updatedAt: Long
) {
    val progress: Float get() = if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f
    fun toItem() = SearchItem(subjectId, subjectType, title, cover, null, null, null)
}

/** Subtitle appearance settings. */
@Serializable
data class SubStyle(
    val sizeSp: Int = 20,
    val textColor: Long = 0xFFFFFFFF,     // ARGB
    val bgOpacity: Int = 35,              // 0..100 (background box behind text)
    val edge: Int = 1,                    // 0 none, 1 shadow, 2 outline
    val textOpacity: Int = 100,           // 0..100
    val font: Int = 0                     // 0 default, 1 serif, 2 mono, 3 bold-sans
)

/** Shared persistence (same "moo" prefs used by the ViewModel). */
object Store {
    private val json = Json { ignoreUnknownKeys = true }
    private fun p(ctx: Context) = ctx.getSharedPreferences("moo", Context.MODE_PRIVATE)

    // ---- subtitle style ----
    fun subStyle(ctx: Context): SubStyle =
        runCatching { json.decodeFromString<SubStyle>(p(ctx).getString("substyle", "") ?: "") }.getOrDefault(SubStyle())
    fun saveSubStyle(ctx: Context, s: SubStyle) =
        p(ctx).edit().putString("substyle", json.encodeToString(s)).apply()

    // ---- watch history / resume ----
    private fun key(id: String, se: Int, ep: Int) = "$id|$se|$ep"

    fun getPos(ctx: Context, id: String, se: Int, ep: Int): Long =
        history(ctx).firstOrNull { key(it.subjectId, it.se, it.ep) == key(id, se, ep) }?.posMs ?: 0L

    fun savePos(ctx: Context, e: WatchEntry) {
        val list = ArrayList(history(ctx))
        list.removeAll { key(it.subjectId, it.se, it.ep) == key(e.subjectId, e.se, e.ep) }
        // drop near-finished (>95%) so they don't clutter "continue watching"
        if (e.durMs <= 0 || e.posMs < e.durMs * 0.95) list.add(0, e)
        while (list.size > 60) list.removeAt(list.size - 1)
        p(ctx).edit().putString("watch", runCatching { json.encodeToString(list.toList()) }.getOrDefault("[]")).apply()
    }

    fun history(ctx: Context): List<WatchEntry> =
        runCatching { json.decodeFromString<List<WatchEntry>>(p(ctx).getString("watch", "[]") ?: "[]") }
            .getOrDefault(emptyList())
            .sortedByDescending { it.updatedAt }
}
