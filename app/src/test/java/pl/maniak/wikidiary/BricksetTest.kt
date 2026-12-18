package pl.maniak.wikidiary

import java.io.IOException
import java.util.Date
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import pl.maniak.wikidiary.core.date.SelectedDateStore
import pl.maniak.wikidiary.feature.brickset.BricksetModel
import pl.maniak.wikidiary.feature.brickset.BricksetSearch
import pl.maniak.wikidiary.feature.brickset.BricksetViewModel
import pl.maniak.wikidiary.feature.brickset.parseBricksetResponse
import pl.maniak.wikidiary.feature.diary.composer.Capture
import pl.maniak.wikidiary.feature.diary.composer.QuickCapture
import pl.maniak.wikidiary.feature.diary.domain.NotesExportContributor
import pl.maniak.wikidiary.feature.diary.domain.Tag
import pl.maniak.wikidiary.feature.diary.ui.DiaryNavigation
import pl.maniak.wikidiary.feature.export.domain.WikiExporter
import pl.maniak.wikidiary.testing.InMemoryConfig
import pl.maniak.wikidiary.testing.MainDispatcherRule
import pl.maniak.wikidiary.testing.TestRepositories
import pl.maniak.wikidiary.testing.inMemoryDatabase
import pl.maniak.wikidiary.testing.nextValueAfter

@RunWith(RobolectricTestRunner::class)
class BricksetTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()
    private val database = inMemoryDatabase()
    private val repositories = TestRepositories(database)
    private val date = Date(1_728_480_000_000)
    private val model = BricksetModel(
        "60494", 1, "Dump Truck & Front End Loader",
        "https://brickset.com/sets/60494-1/Dump-Truck-Front-End-Loader",
        "https://images.brickset.com/sets/large/60494-1.jpg",
    )

    @After fun tearDown() = database.close()

    @Test fun commandOpensPanelWithNumber() {
        assertEquals(Capture.Navigate(DiaryNavigation.Brickset("60494")), QuickCapture.parse("/lego 60494", emptyList()))
        assertEquals(Capture.Navigate(DiaryNavigation.Brickset()), QuickCapture.parse("/lego", emptyList()))
    }

    @Test fun apiResponseFiltersByNumberAndVariant() {
        val response = """
            {"status":"success","sets":[
              {"number":"60494","numberVariant":1,"name":"Dump Truck & Front End Loader",
               "bricksetURL":"https://brickset.com/sets/60494-1/Dump-Truck-Front-End-Loader",
               "image":{"imageURL":"https://images.brickset.com/sets/large/60494-1.jpg"}},
              {"number":"160494","numberVariant":1,"name":"Other",
               "bricksetURL":"https://brickset.com/sets/160494-1/Other","image":{}}
            ]}
        """.trimIndent()
        assertEquals(listOf(model), parseBricksetResponse(response, "60494"))
        assertEquals(listOf(model), parseBricksetResponse(response, "60494-1"))
        assertTrue(parseBricksetResponse(response, "60494-2").isEmpty())
    }

    @Test fun rejectsApiErrorAndMalformedResponse() {
        assertThrows(IOException::class.java) { parseBricksetResponse("""{"status":"error"}""", "60494") }
        assertThrows(IOException::class.java) { parseBricksetResponse("""{"status":"success"}""", "60494") }
    }

    @Test fun savesSelectedModelAndExportsImageOutsideTagGroup() = runBlocking {
        repositories.tags.saveTag(Tag(0, "LEGO", "Hobby"))
        val config = InMemoryConfig().apply { setBricksetApiKey("test-key") }
        val viewModel = BricksetViewModel(
            object : BricksetSearch {
                override suspend fun search(number: String, apiKey: String): List<BricksetModel> {
                    assertEquals("60494", number)
                    assertEquals("test-key", apiKey)
                    return listOf(model)
                }
            },
            repositories.notes, repositories.tags, SelectedDateStore(date), config,
        )
        withTimeout(5_000) { viewModel.uiState.first { it.tags.isNotEmpty() } }
        viewModel.open("60494", "session")
        val result = withTimeout(5_000) { viewModel.uiState.first { it.searched } }
        viewModel.select(result.results.single())
        viewModel.selectTag(result.tags.single())
        val note = repositories.notes.observeNotes().nextValueAfter { viewModel.save() }.single()
        assertEquals("LEGO", note.tag)
        assertEquals("Hobby", note.category)
        assertEquals(date, note.date)
        val exported = WikiExporter(listOf(NotesExportContributor(repositories.notes.observeNotes()))).document().first()
        assertTrue(exported.contains("Dodano nowy model do kolekcji [[${model.url}|Lego 60494 - ${model.name}]]"))
        assertTrue(exported.contains("\n\n{{ ${model.imageUrl}?200 }}"))
        repositories.notes.deleteNoteById(note.id)
        assertFalse(WikiExporter(listOf(NotesExportContributor(repositories.notes.observeNotes()))).document().first().contains("images.brickset.com"))
    }

    @Test fun missingKeyDoesNotSendRequest() = runBlocking {
        var called = false
        val viewModel = BricksetViewModel(
            object : BricksetSearch {
                override suspend fun search(number: String, apiKey: String): List<BricksetModel> {
                    called = true
                    return emptyList()
                }
            },
            repositories.notes, repositories.tags, SelectedDateStore(date), InMemoryConfig(),
        )
        viewModel.open("60494", "session")
        assertFalse(called)
        assertTrue(viewModel.uiState.value.error.orEmpty().contains("klucz API"))
    }
}
