package com.wwgtr.moo

data class SearchItem(
    val subjectId: String,
    val subjectType: Int,          // 1 = movie, 2 = tv
    val title: String,
    val cover: String?,
    val year: String?,
    val rating: String?,
    val description: String?
) {
    val isTv: Boolean get() = subjectType == 2
}

data class StreamOption(
    val url: String,
    val resolutionLabel: String,   // e.g. "1080p" or "Auto"
    val format: String,
    val sizeBytes: Long?,
    val headers: Map<String, String>,
    val isDash: Boolean
)

data class SubtitleTrack(
    val url: String,
    val language: String,          // BCP-ish code or name
    val label: String
)

data class SeasonInfo(val season: Int, val episodes: List<Int>)

data class PlayResolved(
    val title: String,
    val streams: List<StreamOption>,
    val subtitles: List<SubtitleTrack>
)
