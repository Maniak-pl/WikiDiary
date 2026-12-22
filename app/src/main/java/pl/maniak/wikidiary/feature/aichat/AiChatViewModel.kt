package pl.maniak.wikidiary.feature.aichat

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
import pl.maniak.wikidiary.feature.summary.ChatModel

data class AiChatState(
    val messages: List<ChatMessage> = emptyList(),
    val input: String = "",
    val installed: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val tags: List<Tag> = emptyList(),
    val selectedTag: Tag? = null,
    val date: Date = Date(),
    val note: String? = null,
)

internal fun prepareResponseForNote(value: String): String {
    var lines = value.trim().lines()
    if (lines.size >= 2 && lines.first().trim().startsWith("```") && lines.last().trim() == "```") {
        lines = lines.drop(1).dropLast(1)
    }
    lines = lines.filter { it.isNotBlank() }
    if (lines.isEmpty()) return ""
    val first = lines.first()
    val firstIndent = first.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
    val firstHasBullet = first.trimStart().startsWith("* ") || first.trimStart().startsWith("- ")
    fun content(line: String): String = line.trim().removePrefix("* ").removePrefix("- ")
    return buildString {
        append(content(first))
        lines.drop(1).forEach { line ->
            val indentation = line.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            val hasBullet = line.trimStart().startsWith("* ") || line.trimStart().startsWith("- ")
            val base = if (firstHasBullet) firstIndent + 2 else 2
            val extra = if (hasBullet) (indentation - base).coerceAtLeast(0) else 0
            append("\n      ")
            repeat(extra) { append(' ') }
            append("* ")
            append(content(line))
        }
    }
}

class AiChatViewModel(
    private val dao: ChatMessageDao,
    private val model: ChatModel,
    private val rules: AiRules,
    private val notes: WikiNoteRepository,
    tags: TagRepository,
    selectedDate: SelectedDateStore,
    private val config: Config,
) : ViewModel() {
    private val state = MutableStateFlow(AiChatState(installed = model.installed, date = selectedDate.date.value))
    val uiState: StateFlow<AiChatState> = state

    init {
        viewModelScope.launch { dao.observe().collect { messages -> state.update { it.copy(messages = messages) } } }
        viewModelScope.launch {
            tags.observeTags().collect { values ->
                state.update { current ->
                    current.copy(tags = values, selectedTag = values.firstOrNull { it.id == current.selectedTag?.id })
                }
            }
        }
        viewModelScope.launch { selectedDate.date.collect { date -> state.update { it.copy(date = date) } } }
    }

    fun refreshModel() { state.update { it.copy(installed = model.installed) } }
    fun input(value: String) { if (!state.value.busy) state.update { it.copy(input = value, error = null) } }
    fun selectTag(tag: Tag) { state.update { it.copy(selectedTag = tag) } }
    fun editNote(value: String) { state.update { it.copy(note = value) } }
    fun prepareNote(value: String) { state.update { it.copy(note = prepareResponseForNote(value), error = null) } }
    fun dismissNote() { state.update { it.copy(note = null) } }

    fun send() {
        val message = state.value.input.trim()
        if (state.value.busy || !state.value.installed || message.isBlank()) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                dao.insert(ChatMessage(isUser = true, text = message))
                state.update { it.copy(input = "") }
                val reply = model.reply(dao.getAll(), rules.rules.value)
                dao.insert(ChatMessage(isUser = false, text = reply))
                state.update { it.copy(busy = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                state.update { it.copy(busy = false, error = e.message ?: "Nie udało się uzyskać odpowiedzi.") }
            } catch (e: SQLiteException) {
                state.update { it.copy(busy = false, error = "Nie udało się zapisać rozmowy.") }
            } catch (e: RuntimeException) {
                state.update { it.copy(busy = false, error = "Nie udało się uruchomić modelu na tym urządzeniu.") }
            }

        }
    }

    fun clear() {
        if (state.value.busy) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                dao.clear()
                state.update { it.copy(busy = false, input = "", note = null) }
            } catch (e: SQLiteException) {
                state.update { it.copy(busy = false, error = "Nie udało się usunąć rozmowy.") }
            }
        }
    }

    fun deleteLast() {
        if (state.value.busy || state.value.messages.isEmpty()) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                dao.deleteLast()
                state.update { it.copy(busy = false) }
            } catch (e: SQLiteException) {
                state.update { it.copy(busy = false, error = "Nie udało się usunąć wiadomości.") }
            }
        }
    }

    fun saveNote() {
        val form = state.value
        val content = form.note?.trim().orEmpty()
        val tag = form.selectedTag ?: return
        if (form.busy || content.isBlank()) return
        state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                notes.saveNote(WikiNote(tag = tag.name, category = tag.category, date = form.date, content = content))
                config.setLastUpdated(System.currentTimeMillis())
                state.update { it.copy(busy = false, note = null) }
            } catch (e: SQLiteException) {
                state.update { it.copy(busy = false, error = "Nie udało się zapisać notatki.") }
            }
        }

    }
}
