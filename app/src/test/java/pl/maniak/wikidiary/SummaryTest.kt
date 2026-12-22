package pl.maniak.wikidiary

import java.io.IOException
import java.util.Date
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import pl.maniak.wikidiary.core.date.SelectedDateStore
import pl.maniak.wikidiary.feature.diary.composer.Capture
import pl.maniak.wikidiary.feature.diary.composer.QuickCapture
import pl.maniak.wikidiary.feature.diary.domain.Tag
import pl.maniak.wikidiary.feature.diary.domain.NotesExportContributor
import pl.maniak.wikidiary.feature.diary.ui.DiaryNavigation
import pl.maniak.wikidiary.feature.export.domain.WikiExporter
import pl.maniak.wikidiary.feature.summary.SummaryModel
import pl.maniak.wikidiary.feature.summary.SummaryViewModel
import pl.maniak.wikidiary.feature.summary.selectFragments
import pl.maniak.wikidiary.feature.summary.sourceFragments
import pl.maniak.wikidiary.feature.summary.splitInput
import pl.maniak.wikidiary.testing.InMemoryConfig
import pl.maniak.wikidiary.testing.MainDispatcherRule
import pl.maniak.wikidiary.testing.TestRepositories
import pl.maniak.wikidiary.testing.inMemoryDatabase
import pl.maniak.wikidiary.testing.nextValueAfter

@RunWith(RobolectricTestRunner::class)
class SummaryTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()
    private val database = inMemoryDatabase()
    private val repositories = TestRepositories(database)
    private val date = Date(1_728_480_000_000)

    @After fun close() = database.close()

    @Test fun commandOpensSummary() {
        assertEquals(Capture.Navigate(DiaryNavigation.Summary), QuickCapture.parse("/podsumuj", emptyList()))
    }

    @Test fun longTextSplitsWithoutBreakingWordsOrEmoji() {
        val text = ("Treść z emoji 😊 oraz słowami. ".repeat(120)).trim()
        val chunks = splitInput(text)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 1200 && !Character.isLowSurrogate(it.first()) })
        assertEquals(text, chunks.joinToString(" "))
    }

    @Test fun denseTextSplitsToFitModelTokenLimit() {
        val text = "a".repeat(75) + "😊" + "b".repeat(75)
        val chunks = splitInput(text) { it.length <= 20 }
        assertTrue(chunks.all { it.length <= 20 && !Character.isLowSurrogate(it.first()) })
        assertEquals(text, chunks.joinToString(""))
    }

    @Test fun selectionsUseOriginalFragmentsInSourceOrder() {
        val source = "Warsztaty fotograficzne. Przerwa na kawę.\nOrganizator: Anna Nowak"
        val fragments = sourceFragments(source)
        assertEquals(
            listOf("Warsztaty fotograficzne.", "Organizator: Anna Nowak"),
            selectFragments(fragments, "[3, 1, 1]"),
        )
    }

    @Test fun retainsDatesAmountsAndTheirFieldLabels() {
        val fragments = listOf("Nagroda", "Wartość nagrody", "### 500 PLN", "Data 15 grudnia 2026", "Opis")
        assertEquals(
            listOf("Nagroda", "Wartość nagrody", "### 500 PLN", "Data 15 grudnia 2026"),
            selectFragments(fragments, "1"),
        )
    }

    @Test fun selectedFieldLabelIncludesItsValue() {
        val fragments = listOf("Poziom nagrody", "### Wyróżnienie", "Pozostałe informacje")
        assertEquals(fragments.take(2), selectFragments(fragments, "1"))
    }

    @Test fun invalidModelSelectionsAreRejected() {
        val fragments = listOf("Spotkanie", "250 zł")
        for (response in listOf("", "Spotkanie", "1, 3", "1, 2 i 3", "99999999999999")) {
            try {
                selectFragments(fragments, response)
                throw AssertionError("Expected invalid selection to fail: $response")
            } catch (_: IOException) {
            }
        }
    }

    @Test fun generatedTextRequiresReviewAndSavesUnderSelectedTagAndDate() = runBlocking {
        repositories.tags.saveTag(Tag(0, "Praca", "Work"))
        var source = ""
        val model = object : SummaryModel {
            override val installed = true
            override suspend fun download(progress: (Int) -> Unit) = Unit
            override suspend fun summarize(text: String, progress: (Int, Int) -> Unit): List<String> {
                source = text
                return listOf("Dłuższy tekst")
            }
        }
        val vm = SummaryViewModel(model, repositories.notes, repositories.tags, SelectedDateStore(date), InMemoryConfig())
        val tags = withTimeout(5_000) { vm.uiState.first { it.tags.isNotEmpty() } }.tags
        vm.input("  Dłuższy tekst  ")
        vm.generate()
        withTimeout(5_000) { vm.uiState.first { it.hasResult } }
        assertEquals("Dłuższy tekst", source)
        assertTrue(repositories.notes.getNotes().isEmpty())
        vm.result("Poprawiona notatka")
        vm.tag(tags.single())
        val saved = repositories.notes.observeNotes().nextValueAfter { vm.save() }.single()
        assertEquals("Poprawiona notatka", saved.content)
        assertEquals("Praca", saved.tag)
        assertEquals("Work", saved.category)
        assertEquals(date, saved.date)
    }

    @Test fun extractiveSummaryExportsUnderSelectedDateAndTag() = runBlocking {
        repositories.tags.saveTag(Tag(0, "Praca", "Work"))
        val model = object : SummaryModel {
            override val installed = true
            override suspend fun download(progress: (Int) -> Unit) = Unit
            override suspend fun summarize(text: String, progress: (Int, Int) -> Unit) =
                listOf("Warsztaty 12 maja.", "Koszt: 250 zł.")
        }
        val vm = SummaryViewModel(model, repositories.notes, repositories.tags, SelectedDateStore(date), InMemoryConfig())
        val tag = withTimeout(5_000) { vm.uiState.first { it.tags.isNotEmpty() } }.tags.single()
        vm.input("Warsztaty 12 maja. Koszt: 250 zł.")
        vm.tag(tag)
        vm.generate()
        val result = withTimeout(5_000) { vm.uiState.first { it.hasResult } }.result
        assertEquals("**Podsumowanie**\n      * Warsztaty 12 maja.\n      * Koszt: 250 zł.", result)
        withTimeout(5_000) { repositories.notes.observeNotes().nextValueAfter { vm.save() } }
        val export = WikiExporter(listOf(NotesExportContributor(repositories.notes.observeNotes()))).document().first()
        assertTrue(export.contains("    * **Podsumowanie**\n      * Warsztaty 12 maja.\n      * Koszt: 250 zł."))
        assertTrue(export.contains("[[:Work:Projekt - Praca"))
    }

    @Test fun rejectsModelTextThatIsNotInSource() = runBlocking {
        val model = object : SummaryModel {
            override val installed = true
            override suspend fun download(progress: (Int) -> Unit) = Unit
            override suspend fun summarize(text: String, progress: (Int, Int) -> Unit) = listOf("Koszt: 500 zł")
        }
        val vm = SummaryViewModel(model, repositories.notes, repositories.tags, SelectedDateStore(date), InMemoryConfig())
        vm.input("Koszt: 250 zł")
        vm.generate()
        val state = withTimeout(5_000) { vm.uiState.first { it.error != null } }
        assertFalse(state.hasResult)
        assertTrue(state.error!!.contains("źródłowym"))
    }

    @Test fun changingInputClearsPreviousResult() = runBlocking {
        val model = object : SummaryModel {
            override val installed = true
            override suspend fun download(progress: (Int) -> Unit) = Unit
            override suspend fun summarize(text: String, progress: (Int, Int) -> Unit) = listOf("Pierwszy tekst")
        }
        val vm = SummaryViewModel(model, repositories.notes, repositories.tags, SelectedDateStore(date), InMemoryConfig())
        vm.input("Pierwszy tekst")
        vm.generate()
        withTimeout(5_000) { vm.uiState.first { it.hasResult } }
        vm.input("Inny tekst")
        assertFalse(vm.uiState.value.hasResult)
        assertEquals("", vm.uiState.value.result)
    }

    @Test fun downloadFailureIsVisible() = runBlocking {
        val model = object : SummaryModel {
            override val installed = false
            override suspend fun download(progress: (Int) -> Unit) { throw IOException("Brak sieci") }
            override suspend fun summarize(text: String, progress: (Int, Int) -> Unit) = emptyList<String>()
        }
        val vm = SummaryViewModel(model, repositories.notes, repositories.tags, SelectedDateStore(date), InMemoryConfig())
        vm.download()
        val state = withTimeout(5_000) { vm.uiState.first { it.error != null } }
        assertEquals("Brak sieci", state.error)
        assertFalse(state.installed)
    }
}
