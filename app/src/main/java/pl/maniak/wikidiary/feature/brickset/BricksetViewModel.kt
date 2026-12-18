package pl.maniak.wikidiary.feature.brickset

import android.database.sqlite.SQLiteException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.util.Date
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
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

data class BricksetState(
    val query: String = "",
    val results: List<BricksetModel> = emptyList(),
    val selected: BricksetModel? = null,
    val tags: List<Tag> = emptyList(),
    val tag: Tag? = null,
    val date: Date = Date(),
    val loading: Boolean = false,
    val searched: Boolean = false,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val error: String? = null,
)

class BricksetViewModel(
    private val search: BricksetSearch,
    private val notes: WikiNoteRepository,
    tags: TagRepository,
    selectedDate: SelectedDateStore,
    private val config: Config,
) : ViewModel() {
    private val state = MutableStateFlow(BricksetState(date = selectedDate.date.value))
    val uiState: StateFlow<BricksetState> = state
    private var request: Job? = null
    private var saveJob: Job? = null
    private var sessionId: String? = null

    init {
        viewModelScope.launch {
            tags.observeTags().collect { tags ->
                state.update { it.copy(tags = tags, tag = tags.firstOrNull { tag -> tag.id == it.tag?.id }) }
            }
        }
        viewModelScope.launch {
            selectedDate.date.collect { date -> state.update { it.copy(date = date) } }
        }
    }

    suspend fun open(query: String, sessionId: String) {
        if (this.sessionId == sessionId) return
        saveJob?.join()
        request?.cancel()
        this.sessionId = sessionId
        state.update { BricksetState(query = query, tags = it.tags, date = it.date) }
        if (query.isNotBlank()) search()
    }

    fun changeQuery(query: String) {
        if (state.value.saving || state.value.saved) return
        request?.cancel()
        state.update {
            it.copy(query = query, results = emptyList(), selected = null, loading = false, searched = false, error = null)
        }
    }

    fun search() {
        if (state.value.saving || state.value.saved) return
        val query = state.value.query.trim()
        val key = config.bricksetApiKey.value
        if (!Regex("[A-Za-z0-9]+(?:-[0-9]+)?").matches(query)) {
            state.update { it.copy(error = "Wpisz numer zestawu, np. 60494 lub 60494-1.") }
            return
        }
        if (key.isBlank()) {
            state.update { it.copy(error = "Dodaj klucz API Brickset w ustawieniach aplikacji.") }
            return
        }
        request?.cancel()
        state.update { it.copy(loading = true, results = emptyList(), selected = null, searched = false, error = null) }
        request = viewModelScope.launch {
            try {
                val results = search.search(query, key)
                ensureActive()
                state.update { it.copy(loading = false, searched = true, results = results) }
            } catch (exception: IOException) {
                ensureActive()
                state.update { it.copy(loading = false, error = exception.message ?: "Nie udało się wyszukać zestawu.") }
            }
        }
    }

    fun select(model: BricksetModel?) {
        if (!state.value.saving && !state.value.saved) state.update { it.copy(selected = model, error = null) }
    }

    fun selectTag(tag: Tag) {
        if (!state.value.saving && !state.value.saved) state.update { it.copy(tag = tag, error = null) }
    }

    fun save() {
        val form = state.value
        if (form.saving || form.saved) return
        val model = form.selected
        val tag = form.tag
        if (model == null || tag == null || model.imageUrl == null) {
            state.update { it.copy(error = "Wybierz zestaw ze zdjęciem oraz tag.") }
            return
        }
        state.update { it.copy(saving = true, error = null) }
        saveJob = viewModelScope.launch {
            try {
                notes.saveNote(WikiNote(tag = tag.name, category = tag.category, date = form.date, content = BricksetNote.content(model)))
                config.setLastUpdated(System.currentTimeMillis())
                state.update { it.copy(saving = false, saved = true) }
            } catch (exception: SQLiteException) {
                state.update { it.copy(saving = false, error = "Nie udało się zapisać zestawu.") }
            }
        }
    }
}
