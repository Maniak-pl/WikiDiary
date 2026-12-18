package pl.maniak.wikidiary

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.util.Date
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import pl.maniak.wikidiary.core.date.SelectedDateStore
import pl.maniak.wikidiary.core.database.WikiNoteDatabase
import pl.maniak.wikidiary.feature.backup.BackupFile
import pl.maniak.wikidiary.feature.backup.ConfigurationStore
import pl.maniak.wikidiary.feature.diary.domain.Tag
import pl.maniak.wikidiary.feature.diary.domain.VisitedPlace
import pl.maniak.wikidiary.feature.diary.domain.VisitedPlaceResolver
import pl.maniak.wikidiary.feature.diary.composer.Capture
import pl.maniak.wikidiary.feature.diary.composer.QuickCapture
import pl.maniak.wikidiary.feature.diary.domain.NotesExportContributor
import pl.maniak.wikidiary.feature.export.domain.WikiExporter
import pl.maniak.wikidiary.feature.diary.ui.DiaryIntent
import pl.maniak.wikidiary.feature.diary.ui.DiaryViewModel
import pl.maniak.wikidiary.feature.diary.ui.TagEditorIntent
import pl.maniak.wikidiary.feature.diary.ui.TagEditorViewModel
import pl.maniak.wikidiary.feature.people.domain.Person
import pl.maniak.wikidiary.feature.people.domain.PersonGender
import pl.maniak.wikidiary.feature.todo.domain.AddTodo
import pl.maniak.wikidiary.testing.InMemoryConfig
import pl.maniak.wikidiary.testing.MainDispatcherRule
import pl.maniak.wikidiary.testing.TestRepositories
import pl.maniak.wikidiary.testing.inMemoryDatabase
import pl.maniak.wikidiary.testing.nextValueAfter

@RunWith(RobolectricTestRunner::class)
class DiaryViewModelTest {

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private val database = inMemoryDatabase()
    private val repositories = TestRepositories(database)
    private val diaryDay = Date(1_728_480_000_000)
    private val visitedPlaceResolver = VisitedPlaceResolver {
        VisitedPlace("Oxygen Residence", "Oxygen Residence, Wronia 45, 00-870 Warszawa")
    }
    private val viewModel by lazy {
        DiaryViewModel(
            repositories.notes,
            repositories.tags,
            repositories.people,
            InMemoryConfig(),
            SelectedDateStore(diaryDay),
            AddTodo(repositories.todos, repositories.notes, InMemoryConfig()),
            visitedPlaceResolver
        )
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun coloredProjectTagSurvivesBackupReinstallAndAppearsInDiary() = runBlocking {
        WikiNoteDatabase.populateInitialData(database)
        val editor = TagEditorViewModel(repositories.tags, repositories.categories)
        val selectedColor = Color(0xFF673AB7)
        editor.onIntent(TagEditorIntent.SaveTag(0, "Colored backup tag", "Work", selectedColor))
        editor.onIntent(TagEditorIntent.SaveTag(0, "Colored tag without category", "", selectedColor))
        val savedTags = withTimeout(5_000) {
            repositories.tags.observeTags().first { tags -> tags.count { it.color == selectedColor } == 2 }
        }.filter { it.color == selectedColor }.sortedBy { it.id }
        val file = BackupFile(100, ConfigurationStore(database).snapshot()).encode()

        val reinstalled = inMemoryDatabase()
        try {
            WikiNoteDatabase.populateInitialData(reinstalled)
            ConfigurationStore(reinstalled).restore(BackupFile.decode(file).data)
            val restoredRepositories = TestRepositories(reinstalled)
            val restoredViewModel = DiaryViewModel(
                restoredRepositories.notes,
                restoredRepositories.tags,
                restoredRepositories.people,
                InMemoryConfig(),
                SelectedDateStore(diaryDay),
                AddTodo(restoredRepositories.todos, restoredRepositories.notes, InMemoryConfig()),
                visitedPlaceResolver
            )
            val restoredTags = withTimeout(5_000) {
                restoredViewModel.uiState.first { state ->
                    state.tags.count { it.color == selectedColor } == 2
                }
            }.tags.filter { it.color == selectedColor }.sortedBy { it.id }
            assertEquals(savedTags, restoredTags)
            assertEquals(
                mapOf("Colored backup tag" to "Work", "Colored tag without category" to ""),
                restoredTags.associate { it.name to it.category },
            )
            assertTrue(restoredTags.all { it.color.toArgb() == selectedColor.toArgb() })
        } finally {
            reinstalled.close()
        }
    }

    @Test
    fun mapsLinkCreatesVisitedPlaceNoteUnderSelectedTag() = runBlocking {
        repositories.tags.saveTag(Tag(1, "Travels", "Trips"))
        val url = "https://maps.app.goo.gl/2wrtkaZrBkUwkMX29"
        val notes = repositories.notes.observeNotes().nextValueAfter {
            viewModel.onIntent(DiaryIntent.VisitPlace(Tag(1, "Travels", "Trips"), url))
        }

        assertEquals("Travels", notes.single().tag)
        assertEquals("Trips", notes.single().category)
        assertEquals(diaryDay, notes.single().date)
        assertEquals(
            "🌍 Odwiedzone miejsce [[$url|Oxygen Residence]] " +
                "(adres: Oxygen Residence, Wronia 45, 00-870 Warszawa)",
            notes.single().content
        )
    }

    @Test
    fun restoredCustomTagsBecomeVisibleInAlreadyOpenedDiary() = runBlocking {
        repositories.tags.saveTag(Tag(0, "Restored custom tag", "Work", Date(12345)))
        val store = ConfigurationStore(database)
        val backup = store.snapshot()
        repositories.tags.deleteAllTags()
        withTimeout(5_000) { viewModel.uiState.first { it.tags.isEmpty() } }
        val restored = viewModel.uiState.nextValueAfter { store.restore(backup) }
        assertEquals(listOf("Restored custom tag"), restored.tags.map { it.name })
        assertEquals("Work", restored.tags.single().category)
    }

    @Test
    fun savedNoteLinksMentionedPersonOnSelectedDay() = runBlocking {
        repositories.people.savePerson(Person(name = "Martyn Pekala", gender = PersonGender.MALE))

        val note = repositories.notes.observeNotes().nextValueAfter {
            viewModel.onIntent(
                DiaryIntent.AddNote(
                    tag = Tag(id = 0, name = "Work", category = "Projects"),
                    content = "Umwowlem sie z @Martyn Pekala na spotaknie"
                )
            )
        }.single()

        assertEquals("Work", note.tag)
        assertEquals("Projects", note.category)
        assertEquals(diaryDay, note.date)
        assertEquals(
            "Umwowlem sie z **🙍🏻‍♂️ [[:Community:Martyn Pekala]]** na spotaknie",
            note.content
        )
        assertEquals(listOf("Martyn Pekala"), note.people.map(Person::name))
    }

    @Test
    fun noteMarkedForCompletionIsSavedWithTheMarker() = runBlocking {
        val note = repositories.notes.observeNotes().nextValueAfter {
            viewModel.onIntent(
                DiaryIntent.AddNote(tag = Tag(id = 0, name = "Today"), content = "Wizyta", needsCompletion = true)
            )
        }.single()

        assertEquals(true, note.needsCompletion)
    }

    @Test
    fun reflectionCommandsCreateGroupsOnceAndExportOnSelectedDayWithMentions() = runBlocking {
        repositories.people.savePerson(Person(name = "Jan Nowak", gender = PersonGender.MALE))
        val inputs = listOf(
            "/mysl Warto zwolnić /fixme",
            "/mysl Druga myśl",
            "/wdzieczny Za spacer z @Jan Nowak",
            "/wdzieczny Za odpoczynek"
        )
        val captures = inputs.map { QuickCapture.parse(it, emptyList()) }
        captures.forEach { capture ->
            check(capture is Capture.SaveNote)
            viewModel.onIntent(DiaryIntent.AddNote(capture.tag, capture.content, capture.needsCompletion))
        }
        val notes = withTimeout(5_000) { repositories.notes.observeNotes().first { it.size == 4 } }
        val tags = withTimeout(5_000) { repositories.tags.observeTags().first { it.size == 2 } }
        assertEquals(setOf("Przemyślenia", "Kronika wdzięczności"), tags.map { it.name }.toSet())
        assertTrue(notes.all { it.date == diaryDay })
        assertTrue(notes.first().needsCompletion)
        assertEquals(listOf("Jan Nowak"), notes[2].people.map(Person::name))

        val export = WikiExporter(listOf(NotesExportContributor(repositories.notes.observeNotes())))
            .document().first()
        assertTrue(export.contains("  * **Przemyślenia**"))
        assertTrue(export.contains("  * **Kronika wdzięczności**"))
        assertTrue(export.contains("    * Warto zwolnić FIXME\n"))
        assertTrue(export.contains("    * Druga myśl\n"))
        assertTrue(export.contains("[[:Community:Jan Nowak]]"))
        assertTrue(export.contains("    * Za odpoczynek\n"))
        assertFalse(export.contains("/mysl"))
        assertFalse(export.contains("/wdzieczny"))
    }

    @Test
    fun clickedTagPathReusesExistingReflectionGroupInsteadOfCreatingDuplicate() = runBlocking {
        repositories.tags.saveTag(Tag(0, "Przemyślenia"))
        val existingTag = repositories.tags.getTags().single()
        val capture = QuickCapture.parseForTag("/mysl Warto zwolnić", Tag(99, "Work"))
        check(capture is Capture.SaveNote)
        val note = repositories.notes.observeNotes().nextValueAfter {
            viewModel.onIntent(DiaryIntent.AddNote(capture.tag, capture.content, capture.needsCompletion))
        }.single()
        assertEquals("Przemyślenia", note.tag)
        assertEquals("Warto zwolnić", note.content)
        assertEquals(existingTag.id, repositories.tags.getTags().single().id)
    }

    @Test
    fun todoCommandAddsTaskAndLogsItUnderToDoTag() = runBlocking {
        val note = repositories.notes.observeNotes().nextValueAfter {
            viewModel.onIntent(DiaryIntent.AddTodo("Umyć garki"))
        }.single()

        assertEquals(listOf("Umyć garki"), repositories.todos.getTodos().map { it.title })
        assertEquals("ToDo", note.tag)
        assertEquals("Dodano zadanie: Umyć garki", note.content)
        assertEquals(diaryDay, note.date)
    }
}
