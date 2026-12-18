package com.wwgtr.moo

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class Tab { HOME, SEARCH, MYLIST, ACCOUNT }

data class MooUi(
    val tab: Tab = Tab.HOME,
    val query: String = "",
    val category: String = "الكل",
    val loading: Boolean = false,
    val results: List<SearchItem> = emptyList(),
    val home: List<SearchItem> = emptyList(),
    val homeLoading: Boolean = false,
    val history: List<String> = emptyList(),
    val suggestions: List<SearchItem> = emptyList(),
    val favorites: List<SearchItem> = emptyList(),
    val error: String? = null,
    val resolving: SearchItem? = null,
    val details: DetailsInfo? = null,
    val detailsLoading: Boolean = false,
    val episodePicker: SearchItem? = null,
    val episodeSeasons: List<SeasonInfo> = emptyList(),
    val episodeLoading: Boolean = false,
    val playReady: PlayResolved? = null,
    val continueWatching: List<WatchEntry> = emptyList(),
    val subStyle: SubStyle = SubStyle()
)

class MooViewModel(app: Application) : AndroidViewModel(app) {
    private val client = MovieBoxClient()
    private val prefs = app.getSharedPreferences("moo", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val app = app
    private val _ui = MutableStateFlow(MooUi(
        history = loadHistory(), favorites = loadFavorites(),
        continueWatching = Store.history(app), subStyle = Store.subStyle(app)
    ))
    val ui: StateFlow<MooUi> = _ui.asStateFlow()
    private var suggestJob: Job? = null

    init { loadHome() }

    fun selectTab(t: Tab) {
        if (t == Tab.HOME) refreshContinue()
        _ui.value = _ui.value.copy(tab = t)
    }

    fun refreshContinue() { _ui.value = _ui.value.copy(continueWatching = Store.history(app)) }

    fun updateSubStyle(s: SubStyle) { Store.saveSubStyle(app, s); _ui.value = _ui.value.copy(subStyle = s) }

    fun resumeEntry(e: WatchEntry) {
        val item = e.toItem()
        doResolve(item, e.se, e.ep)
    }
    fun setCategory(c: String) { _ui.value = _ui.value.copy(category = c) }

    private fun loadHome() {
        _ui.value = _ui.value.copy(homeLoading = true)
        viewModelScope.launch {
            runCatching { client.home() }
                .onSuccess { _ui.value = _ui.value.copy(homeLoading = false, home = it) }
                .onFailure { _ui.value = _ui.value.copy(homeLoading = false, error = it.message) }
        }
    }

    fun setQuery(q: String) {
        _ui.value = _ui.value.copy(query = q)
        suggestJob?.cancel()
        if (q.trim().length < 2) { _ui.value = _ui.value.copy(suggestions = emptyList()); return }
        suggestJob = viewModelScope.launch {
            delay(350)
            runCatching { client.search(q.trim()) }
                .onSuccess { _ui.value = _ui.value.copy(suggestions = it.take(8)) }
        }
    }

    fun search(q: String = _ui.value.query) {
        val query = q.trim(); if (query.isEmpty()) return
        suggestJob?.cancel(); addHistory(query)
        _ui.value = _ui.value.copy(query = query, loading = true, error = null, results = emptyList(), suggestions = emptyList())
        viewModelScope.launch {
            runCatching { client.search(query) }
                .onSuccess { _ui.value = _ui.value.copy(loading = false, results = it, error = if (it.isEmpty()) "لا نتائج" else null) }
                .onFailure { _ui.value = _ui.value.copy(loading = false, error = it.message ?: "خطأ بالبحث") }
        }
    }

    fun openDetails(item: SearchItem) {
        _ui.value = _ui.value.copy(details = DetailsInfo(item, item.cover, null, item.genre, item.description, emptyList(), emptyList()), detailsLoading = true)
        viewModelScope.launch {
            runCatching { client.getDetails(item) }
                .onSuccess { _ui.value = _ui.value.copy(details = it, detailsLoading = false) }
                .onFailure { _ui.value = _ui.value.copy(detailsLoading = false) }
        }
    }
    fun closeDetails() { _ui.value = _ui.value.copy(details = null) }

    fun play(item: SearchItem) {
        if (item.isTv) {
            _ui.value = _ui.value.copy(episodePicker = item, episodeSeasons = emptyList(), episodeLoading = true, error = null)
            viewModelScope.launch {
                runCatching { client.seasons(item.subjectId) }
                    .onSuccess { _ui.value = _ui.value.copy(episodeSeasons = it, episodeLoading = false) }
                    .onFailure { _ui.value = _ui.value.copy(episodeLoading = false) }
            }
            return
        }
        doResolve(item, 0, 0)
    }

    fun resolveEpisode(item: SearchItem, season: Int, episode: Int) {
        _ui.value = _ui.value.copy(episodePicker = null); doResolve(item, season, episode)
    }

    private fun doResolve(item: SearchItem, season: Int, episode: Int) {
        _ui.value = _ui.value.copy(resolving = item, error = null)
        viewModelScope.launch {
            runCatching { client.resolvePlay(item, season, episode) }
                .onSuccess { r ->
                    if (r.streams.isEmpty())
                        _ui.value = _ui.value.copy(resolving = null, error = if (item.isTv) "ما حصّل رابط للحلقة" else "ما حصّل رابط تشغيل")
                    else {
                        PlaybackHolder.subjectId = item.subjectId
                        PlaybackHolder.title = if (item.isTv) "${item.title} - م$season ح$episode" else item.title
                        PlaybackHolder.cover = item.cover
                        PlaybackHolder.subjectType = item.subjectType
                        PlaybackHolder.se = season; PlaybackHolder.ep = episode
                        _ui.value = _ui.value.copy(resolving = null, playReady = r)
                    }
                }
                .onFailure { _ui.value = _ui.value.copy(resolving = null, error = it.message ?: "فشل الحلّ") }
        }
    }

    fun cancelEpisodePicker() { _ui.value = _ui.value.copy(episodePicker = null) }
    fun clearPlay() { _ui.value = _ui.value.copy(playReady = null) }
    fun clearError() { _ui.value = _ui.value.copy(error = null) }

    // --- favorites ---
    fun isFavorite(id: String) = _ui.value.favorites.any { it.subjectId == id }
    fun toggleFavorite(item: SearchItem) {
        val list = ArrayList(_ui.value.favorites)
        if (list.removeAll { it.subjectId == item.subjectId }.not()) list.add(0, item)
        prefs.edit().putString("favorites", runCatching { json.encodeToString(list) }.getOrDefault("[]")).apply()
        _ui.value = _ui.value.copy(favorites = list)
    }
    private fun loadFavorites(): List<SearchItem> =
        runCatching { json.decodeFromString<List<SearchItem>>(prefs.getString("favorites", "[]") ?: "[]") }.getOrDefault(emptyList())

    // --- history ---
    private fun loadHistory(): List<String> =
        prefs.getString("history", "")?.split("\n")?.filter { it.isNotBlank() } ?: emptyList()
    private fun addHistory(q: String) {
        val list = ArrayList(loadHistory()); list.remove(q); list.add(0, q)
        while (list.size > 15) list.removeAt(list.size - 1)
        prefs.edit().putString("history", list.joinToString("\n")).apply()
        _ui.value = _ui.value.copy(history = list)
    }
    fun removeHistory(q: String) {
        val list = ArrayList(loadHistory()); list.remove(q)
        prefs.edit().putString("history", list.joinToString("\n")).apply()
        _ui.value = _ui.value.copy(history = list)
    }
    fun clearHistory() { prefs.edit().remove("history").apply(); _ui.value = _ui.value.copy(history = emptyList()) }

    // category filter
    fun applyCategory(list: List<SearchItem>): List<SearchItem> = when (_ui.value.category) {
        "أفلام" -> list.filter { !it.isTv }
        "مسلسلات" -> list.filter { it.isTv }
        "أنمي" -> list.filter { (it.genre ?: "").contains("Anim", true) || (it.genre ?: "").contains("أنمي") }
        else -> list
    }
}
