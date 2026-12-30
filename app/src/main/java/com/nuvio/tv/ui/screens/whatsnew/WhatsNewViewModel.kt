package com.nuvio.tv.ui.screens.whatsnew

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.whatsnew.NewOnService
import com.nuvio.tv.core.whatsnew.StreamingService
import com.nuvio.tv.core.whatsnew.WhatsNewRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WhatsNewState(
    val service: StreamingService = StreamingService.NETFLIX,
    /** What there is for [service]; null while it loads for the first time, or when it couldn't. */
    val titles: NewOnService? = null,
    val failed: Boolean = false
)

@HiltViewModel
class WhatsNewViewModel @Inject constructor(
    private val repository: WhatsNewRepository,
    private val saved: SavedStateHandle
) : ViewModel() {
    private val _state = MutableStateFlow(
        WhatsNewState(StreamingService.entries.firstOrNull { it.name == saved.get<String>(SERVICE) } ?: StreamingService.NETFLIX)
    )
    val state: StateFlow<WhatsNewState> = _state.asStateFlow()
    private var loading: Job? = null

    init { open(_state.value.service) }

    fun pick(service: StreamingService) {
        if (service != _state.value.service) open(service)
    }

    fun retry() = open(_state.value.service)

    private fun open(service: StreamingService) {
        saved[SERVICE] = service.name
        loading?.cancel()
        _state.value = WhatsNewState(service)
        loading = viewModelScope.launch {
            val before = repository.saved(service)
            if (before != null) _state.update { it.copy(titles = before) }
            if (before != null && repository.isFresh(service)) return@launch
            repository.load(service)
                .onSuccess { found -> _state.update { it.copy(titles = found, failed = false) } }
                .onFailure { _state.update { it.copy(failed = it.titles == null) } }
        }
    }

    private companion object { const val SERVICE = "service" }
}
