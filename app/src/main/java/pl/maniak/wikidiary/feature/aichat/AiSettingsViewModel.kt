package pl.maniak.wikidiary.feature.aichat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pl.maniak.wikidiary.feature.summary.ChatModel

data class AiSettingsState(
    val installed: Boolean = false,
    val busy: Boolean = false,
    val downloading: Boolean = false,
    val progress: Int = 0,
    val rules: String = "",
    val saved: Boolean = false,
    val error: String? = null,
)

class AiSettingsViewModel(private val model: ChatModel, private val rules: AiRules) : ViewModel() {
    private val state = MutableStateFlow(AiSettingsState(installed = model.installed, rules = rules.rules.value))
    val uiState: StateFlow<AiSettingsState> = state

    fun editRules(value: String) { state.update { it.copy(rules = value, saved = false, error = null) } }

    fun saveRules() {
        if (state.value.busy) return
        val value = state.value.rules
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                rules.save(value)
                state.update { it.copy(busy = false, saved = true) }
            } catch (e: IOException) {
                state.update { it.copy(busy = false, error = e.message ?: "Nie udało się zapisać reguł.") }
            }
        }
    }

    fun download() {
        if (state.value.busy || state.value.installed) return
        state.update { it.copy(busy = true, downloading = true, progress = 0, error = null) }
        viewModelScope.launch {
            try {
                model.download { percent -> state.update { it.copy(progress = percent) } }
                state.update { it.copy(busy = false, downloading = false, installed = true) }
            } catch (e: IOException) {
                state.update { it.copy(busy = false, downloading = false, error = e.message ?: "Nie udało się pobrać modelu.") }
            }
        }
    }
}
