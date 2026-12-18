package pl.maniak.wikidiary.feature.diary.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.Date
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pl.maniak.wikidiary.core.config.Config
import pl.maniak.wikidiary.core.date.SelectedDateStore
import pl.maniak.wikidiary.feature.diary.domain.Tag
import pl.maniak.wikidiary.feature.diary.domain.TagRepository
import pl.maniak.wikidiary.feature.diary.domain.VisitedPlaceLookupException
import pl.maniak.wikidiary.feature.diary.domain.VisitedPlaceResolver
import pl.maniak.wikidiary.feature.diary.domain.WikiNote
import pl.maniak.wikidiary.feature.diary.domain.WikiNoteRepository
import pl.maniak.wikidiary.feature.people.domain.Person
import pl.maniak.wikidiary.feature.people.domain.PersonMentionResolver
import pl.maniak.wikidiary.feature.people.domain.PersonRepository
import pl.maniak.wikidiary.feature.todo.domain.AddTodo

data class DiaryUiState(
    val tags: List<Tag> = emptyList(),
    val people: List<Person> = emptyList(),
    val selectedDate: Date = Date(),
    val isResolvingPlace: Boolean = false,
    val placeError: String? = null,
    val savedPlaceCount: Int = 0,
)

sealed interface DiaryIntent {
    data class AddNote(val tag: Tag, val content: String, val needsCompletion: Boolean = false) : DiaryIntent
    data class VisitPlace(val tag: Tag, val url: String) : DiaryIntent
    data object ClearPlaceError : DiaryIntent
    data class AddTag(val name: String) : DiaryIntent
    data class AddTodo(val title: String) : DiaryIntent
}

class DiaryViewModel(
    private val noteRepository: WikiNoteRepository,
    private val tagRepository: TagRepository,
    private val personRepository: PersonRepository,
    private val config: Config,
    private val selectedDate: SelectedDateStore,
    private val addTodo: AddTodo,
    private val visitedPlaceResolver: VisitedPlaceResolver,
) : ViewModel() {
    private val noteSaveMutex = Mutex()
    private val placeSaveState = MutableStateFlow(PlaceSaveState())

    val uiState: StateFlow<DiaryUiState> = combine(
        tagRepository.observeTags(),
        personRepository.observePeople(),
        selectedDate.date,
        placeSaveState,
    ) { tags, people, date, placeState ->
        DiaryUiState(
            tags = tags,
            people = people,
            selectedDate = date,
            isResolvingPlace = placeState.isResolving,
            placeError = placeState.error,
            savedPlaceCount = placeState.savedCount,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        DiaryUiState(
            selectedDate = selectedDate.date.value,
            isResolvingPlace = placeSaveState.value.isResolving,
            placeError = placeSaveState.value.error,
            savedPlaceCount = placeSaveState.value.savedCount,
        )
    )

    fun onIntent(intent: DiaryIntent) {
        when (intent) {
            is DiaryIntent.AddNote -> addNote(intent.tag, intent.content, intent.needsCompletion)
            is DiaryIntent.VisitPlace -> visitPlace(intent.tag, intent.url)
            DiaryIntent.ClearPlaceError -> placeSaveState.value = placeSaveState.value.copy(error = null)
            is DiaryIntent.AddTag -> addTag(intent.name)
            is DiaryIntent.AddTodo -> viewModelScope.launch {
                addTodo(intent.title, selectedDate.date.value)
            }
        }
    }

    private fun addNote(tag: Tag, content: String, needsCompletion: Boolean) {
        val date = selectedDate.date.value
        viewModelScope.launch {
            noteSaveMutex.withLock { saveNote(tag, content, needsCompletion, date) }
        }
    }

    private fun visitPlace(tag: Tag, url: String) {
        if (placeSaveState.value.isResolving) return
        val date = selectedDate.date.value
        placeSaveState.value = placeSaveState.value.copy(isResolving = true, error = null)
        viewModelScope.launch {
            try {
                val place = visitedPlaceResolver.resolve(url)
                val content =
                    "🌍 Odwiedzone miejsce [[$url|${place.name}]] (adres: ${place.address})"
                noteSaveMutex.withLock { saveNote(tag, content, needsCompletion = false, date) }
                placeSaveState.value = placeSaveState.value.copy(
                    isResolving = false,
                    savedCount = placeSaveState.value.savedCount + 1,
                )
            } catch (exception: VisitedPlaceLookupException) {
                placeSaveState.value = placeSaveState.value.copy(
                    isResolving = false,
                    error = exception.message ?: "Nie udało się odczytać miejsca z linku.",
                )
            } finally {
                if (placeSaveState.value.isResolving) {
                    placeSaveState.value = placeSaveState.value.copy(isResolving = false)
                }
            }
        }
    }

    private suspend fun saveNote(tag: Tag, content: String, needsCompletion: Boolean, date: Date) {
        val resolvedTag = if (tag.id == 0L) {
            tagRepository.getTags().firstOrNull { it.name == tag.name } ?: tag
        } else {
            tag
        }
        val people = PersonMentionResolver.resolve(content, personRepository.getPeople())
        noteRepository.saveNoteWithPeople(
            note = WikiNote(
                tag = resolvedTag.name,
                content = PersonMentionResolver.replaceWithWikiLinks(content, people),
                category = resolvedTag.category,
                date = date,
                needsCompletion = needsCompletion,
                people = people
            ),
            personIds = people.map(Person::id)
        )
        config.setLastUpdated(System.currentTimeMillis())
        tagRepository.saveTag(resolvedTag.copy(date = Date()))
    }

    private fun addTag(name: String) {
        viewModelScope.launch { tagRepository.saveTag(Tag(id = 0, name = name)) }
    }

    private data class PlaceSaveState(
        val isResolving: Boolean = false,
        val error: String? = null,
        val savedCount: Int = 0,
    )
}
