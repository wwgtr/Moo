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

data class MooUi(
    val query: String = "",
    val loading: Boolean = false,
    val results: List<SearchItem> = emptyList(),
    val home: List<SearchItem> = emptyList(),
    val homeLoading: Boolean = false,
    val history: List<String> = emptyList(),
    val suggestions: List<SearchItem> = emptyList(),
    val error: String? = null,
    val resolving: SearchItem? = null,
    val episodePicker: SearchItem? = null,
    val episodeSeasons: List<SeasonInfo> = emptyList(),
    val episodeLoading: Boolean = false,
    val playReady: PlayResolved? = null
)

class MooViewModel(app: Application) : AndroidViewModel(app) {
    private val client = MovieBoxClient()
    private val prefs = app.getSharedPreferences("moo", Context.MODE_PRIVATE)
    private val _ui = MutableStateFlow(MooUi(history = loadHistory()))
    val ui: StateFlow<MooUi> = _ui.asStateFlow()

    private var suggestJob: Job? = null

    init { loadHome() }

    private fun loadHome() {
        _ui.value = _ui.value.copy(homeLoading = true)
        viewModelScope.launch {
            runCatching { client.home() }
                .onSuccess { _ui.value = _ui.value.copy(homeLoading = false, home = it) }
                .onFailure { _ui.value = _ui.value.copy(homeLoading = false) }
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
        val query = q.trim()
        if (query.isEmpty()) return
        suggestJob?.cancel()
        addHistory(query)
        _ui.value = _ui.value.copy(query = query, loading = true, error = null, results = emptyList(), suggestions = emptyList())
        viewModelScope.launch {
            runCatching { client.search(query) }
                .onSuccess { _ui.value = _ui.value.copy(loading = false, results = it,
                    error = if (it.isEmpty()) "لا نتائج" else null) }
                .onFailure { _ui.value = _ui.value.copy(loading = false, error = it.message ?: "خطأ بالبحث") }
        }
    }

    fun resolve(item: SearchItem) {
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
        _ui.value = _ui.value.copy(episodePicker = null)
        doResolve(item, season, episode)
    }

    private fun doResolve(item: SearchItem, season: Int, episode: Int) {
        _ui.value = _ui.value.copy(resolving = item, error = null)
        viewModelScope.launch {
            runCatching { client.resolvePlay(item, season, episode) }
                .onSuccess { r ->
                    if (r.streams.isEmpty())
                        _ui.value = _ui.value.copy(resolving = null,
                            error = if (item.isTv) "ما حصّل رابط للموسم/الحلقة" else "ما حصّلت رابط تشغيل")
                    else
                        _ui.value = _ui.value.copy(resolving = null, playReady = r)
                }
                .onFailure { _ui.value = _ui.value.copy(resolving = null, error = it.message ?: "فشل حلّ الرابط") }
        }
    }

    fun cancelEpisodePicker() { _ui.value = _ui.value.copy(episodePicker = null) }
    fun clearPlay() { _ui.value = _ui.value.copy(playReady = null) }
    fun clearError() { _ui.value = _ui.value.copy(error = null) }

    // --- search history (SharedPreferences) ---
    private fun loadHistory(): List<String> =
        prefs.getString("history", "")?.split("\n")?.filter { it.isNotBlank() } ?: emptyList()

    private fun addHistory(q: String) {
        val list = ArrayList(loadHistory())
        list.remove(q); list.add(0, q)
        while (list.size > 15) list.removeAt(list.size - 1)
        prefs.edit().putString("history", list.joinToString("\n")).apply()
        _ui.value = _ui.value.copy(history = list)
    }

    fun removeHistory(q: String) {
        val list = ArrayList(loadHistory()); list.remove(q)
        prefs.edit().putString("history", list.joinToString("\n")).apply()
        _ui.value = _ui.value.copy(history = list)
    }

    fun clearHistory() {
        prefs.edit().remove("history").apply()
        _ui.value = _ui.value.copy(history = emptyList())
    }
}
