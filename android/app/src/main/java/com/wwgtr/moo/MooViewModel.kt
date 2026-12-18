package com.wwgtr.moo

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class MooUi(
    val query: String = "",
    val loading: Boolean = false,
    val results: List<SearchItem> = emptyList(),
    val error: String? = null,
    val resolving: SearchItem? = null,       // item currently being resolved
    val playReady: PlayResolved? = null      // when set, UI shows quality sheet
)

class MooViewModel : ViewModel() {
    private val client = MovieBoxClient()
    private val _ui = MutableStateFlow(MooUi())
    val ui: StateFlow<MooUi> = _ui.asStateFlow()

    fun setQuery(q: String) { _ui.value = _ui.value.copy(query = q) }

    fun search() {
        val q = _ui.value.query.trim()
        if (q.isEmpty()) return
        _ui.value = _ui.value.copy(loading = true, error = null, results = emptyList())
        viewModelScope.launch {
            runCatching { client.search(q) }
                .onSuccess { _ui.value = _ui.value.copy(loading = false, results = it,
                    error = if (it.isEmpty()) "لا نتائج" else null) }
                .onFailure { _ui.value = _ui.value.copy(loading = false, error = it.message ?: "خطأ بالبحث") }
        }
    }

    fun resolve(item: SearchItem) {
        _ui.value = _ui.value.copy(resolving = item, error = null)
        viewModelScope.launch {
            runCatching { client.resolvePlay(item) }
                .onSuccess { r ->
                    if (r.streams.isEmpty())
                        _ui.value = _ui.value.copy(resolving = null, error = "ما حصّلت رابط تشغيل لهذا العنوان")
                    else
                        _ui.value = _ui.value.copy(resolving = null, playReady = r)
                }
                .onFailure { _ui.value = _ui.value.copy(resolving = null, error = it.message ?: "فشل حلّ الرابط") }
        }
    }

    fun clearPlay() { _ui.value = _ui.value.copy(playReady = null) }
    fun clearError() { _ui.value = _ui.value.copy(error = null) }
}
