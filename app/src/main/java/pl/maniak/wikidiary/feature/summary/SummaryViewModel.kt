package pl.maniak.wikidiary.feature.summary

import android.database.sqlite.SQLiteException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pl.maniak.wikidiary.core.config.Config
import pl.maniak.wikidiary.core.date.SelectedDateStore
import pl.maniak.wikidiary.feature.diary.domain.Tag
import pl.maniak.wikidiary.feature.diary.domain.TagRepository
import pl.maniak.wikidiary.feature.diary.domain.WikiNote
import pl.maniak.wikidiary.feature.diary.domain.WikiNoteRepository

data class SummaryState(
    val installed: Boolean = false,
    val input: String = "",
    val result: String = "",
    val hasResult: Boolean = false,
    val tags: List<Tag> = emptyList(),
    val tag: Tag? = null,
    val date: Date = Date(),
    val busy: Boolean = false,
    val status: String? = null,
    val error: String? = null,
    val saved: Boolean = false,
)

class SummaryViewModel(
    private val model: SummaryModel,
    private val notes: WikiNoteRepository,
    tags: TagRepository,
    selectedDate: SelectedDateStore,
    private val config: Config,
) : ViewModel() {
    private val state = MutableStateFlow(SummaryState(installed = model.installed, date = selectedDate.date.value))
    val uiState: StateFlow<SummaryState> = state

    init {
        viewModelScope.launch {
            tags.observeTags().collect { tags ->
                state.update { it.copy(tags = tags, tag = tags.firstOrNull { tag -> tag.id == it.tag?.id }) }
            }
        }
        viewModelScope.launch { selectedDate.date.collect { date -> state.update { it.copy(date = date) } } }
    }

    fun input(value: String) {
        if (!state.value.busy) state.update {
            if (value == it.input) it else it.copy(input = value, result = "", hasResult = false, error = null)
        }
    }
    fun result(value: String) { if (!state.value.busy) state.update { it.copy(result = value, error = null) } }
    fun tag(value: Tag) { if (!state.value.busy) state.update { it.copy(tag = value) } }

    fun download() {
        if (state.value.busy) return
        state.update { it.copy(busy = true, status = "Pobieranie modelu: 0%", error = null) }
        viewModelScope.launch {
            try {
                model.download { percent -> state.update { it.copy(status = "Pobieranie modelu: $percent%") } }
                state.update { it.copy(installed = true, busy = false, status = null) }
            } catch (e: IOException) {
                state.update { it.copy(busy = false, status = null, error = e.message ?: "Nie udało się pobrać modelu.") }
            }
        }
    }

    fun generate() {
        val input = state.value.input.trim()
        if (state.value.busy || input.isBlank()) return
        state.update { it.copy(busy = true, status = "Uruchamianie modelu…", error = null, result = "", hasResult = false) }
        viewModelScope.launch {
            try {
                val fragments = model.summarize(input) { part, total ->
                    state.update { it.copy(status = "Podsumowywanie: $part / $total") }
                }
                if (fragments.isEmpty() || fragments.any { it.isBlank() || !input.contains(it) }) {
                    throw IOException("Nie udało się potwierdzić fragmentów w tekście źródłowym.")
                }
                val summary = fragments.joinToString("\n", prefix = "**Podsumowanie**\n") {
                    "      * ${it.replaceFirst(Regex("^#{1,6}\\s+"), "")}"
                }
                state.update { it.copy(result = summary, hasResult = true, busy = false, status = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                state.update { it.copy(busy = false, status = null, error = e.message ?: "Nie udało się podsumować tekstu.") }
            } catch (e: RuntimeException) {
                state.update { it.copy(busy = false, status = null, error = "Nie udało się uruchomić modelu na tym urządzeniu.") }
            }
        }
    }

    fun save() {
        val form = state.value
        val tag = form.tag ?: return
        if (form.busy || form.saved || form.result.isBlank()) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                notes.saveNote(WikiNote(tag = tag.name, category = tag.category, date = form.date, content = form.result.trim()))
                config.setLastUpdated(System.currentTimeMillis())
                state.update { it.copy(busy = false, saved = true) }
            } catch (e: SQLiteException) {
                state.update { it.copy(busy = false, error = "Nie udało się zapisać notatki.") }
            }
        }
    }
}
