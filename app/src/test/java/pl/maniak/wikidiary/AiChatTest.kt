package pl.maniak.wikidiary

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
import pl.maniak.wikidiary.feature.aichat.AiChatViewModel
import pl.maniak.wikidiary.feature.aichat.AiRules
import pl.maniak.wikidiary.feature.aichat.BASE_AI_RULES
import pl.maniak.wikidiary.feature.aichat.ChatMessage
import pl.maniak.wikidiary.feature.aichat.prepareResponseForNote
import pl.maniak.wikidiary.feature.diary.domain.Tag
import pl.maniak.wikidiary.feature.summary.ChatModel
import pl.maniak.wikidiary.feature.summary.LocalModel
import pl.maniak.wikidiary.testing.InMemoryConfig
import pl.maniak.wikidiary.testing.MainDispatcherRule
import pl.maniak.wikidiary.testing.TestRepositories
import pl.maniak.wikidiary.testing.inMemoryDatabase
import pl.maniak.wikidiary.testing.nextValueAfter

@RunWith(RobolectricTestRunner::class)
class AiChatTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val preferences = context.getSharedPreferences("ai-chat-test", Context.MODE_PRIVATE)
    private val db = inMemoryDatabase()
    private val repositories = TestRepositories(db)
    private val rules = AiRules(preferences)
    private val date = Date(1_728_480_000_000)

    @After fun close() {
        db.close()
        preferences.edit().clear().commit()
    }

    @Test fun conversationAndRulesArePassedToEachReplyAndPersisted() = runBlocking {
        val requests = mutableListOf<Pair<List<ChatMessage>, String>>()
        val model = object : ChatModel {
            override val installed = true
            override suspend fun download(progress: (Int) -> Unit) = Unit
            override suspend fun reply(messages: List<ChatMessage>, rules: String): String {
                requests += messages to rules
                return if (requests.size == 1) "Pierwsza odpowiedź" else "Poprawiona odpowiedź"
            }
        }
        rules.save("Własna reguła")
        val vm = viewModel(model)
        vm.input("Pierwszy tekst")
        vm.send()
        withTimeout(5_000) { vm.uiState.first { it.messages.size == 2 && !it.busy } }
        vm.input("Popraw odpowiedź")
        vm.send()
        withTimeout(5_000) { vm.uiState.first { it.messages.size == 4 && !it.busy } }
        assertEquals(listOf("Pierwszy tekst", "Pierwsza odpowiedź", "Popraw odpowiedź"), requests.last().first.map { it.text })
        assertEquals("Własna reguła", requests.last().second)
        assertEquals("Własna reguła", AiRules(preferences).rules.value)
        assertEquals(4, db.chatMessageDao().getAll().size)
        val prompt = LocalModel(context).chatPrompt(requests.last().first, requests.last().second)
        assertTrue(prompt.contains(BASE_AI_RULES))
        assertTrue(prompt.contains("Własna reguła"))
        assertTrue(prompt.indexOf("Pierwszy tekst") < prompt.indexOf("Popraw odpowiedź"))
        val restored = viewModel(model)
        withTimeout(5_000) { restored.uiState.first { it.messages.size == 4 } }
        restored.deleteLast()
        withTimeout(5_000) { restored.uiState.first { it.messages.size == 3 && !it.busy } }
        restored.clear()
        withTimeout(5_000) { restored.uiState.first { it.messages.isEmpty() && !it.busy } }
        assertTrue(db.chatMessageDao().getAll().isEmpty())
    }

    @Test fun savingAnAnswerTwiceCreatesTwoNotesWithoutEndingChat() = runBlocking {
        repositories.tags.saveTag(Tag(0, "Praca", "Work"))
        val model = object : ChatModel {
            override val installed = true
            override suspend fun download(progress: (Int) -> Unit) = Unit
            override suspend fun reply(messages: List<ChatMessage>, rules: String) = "Propozycja"
        }
        val vm = viewModel(model)
        val tag = withTimeout(5_000) { vm.uiState.first { it.tags.isNotEmpty() } }.tags.single()
        vm.input("Tekst źródłowy")
        vm.send()
        withTimeout(5_000) { vm.uiState.first { it.messages.size == 2 && !it.busy } }
        vm.selectTag(tag)
        vm.prepareNote("Pierwsza wersja")
        repositories.notes.observeNotes().nextValueAfter { vm.saveNote() }
        withTimeout(5_000) { vm.uiState.first { !it.busy && it.note == null } }
        vm.prepareNote("Druga wersja")
        withTimeout(5_000) { repositories.notes.observeNotes().nextValueAfter { vm.saveNote() } }
        val saved = repositories.notes.getNotes()
        assertEquals(setOf("Pierwsza wersja", "Druga wersja"), saved.map { it.content }.toSet())
        assertTrue(saved.all { it.tag == "Praca" && it.date == date })
        assertEquals(2, db.chatMessageDao().getAll().size)
    }

    @Test fun failedGenerationKeepsUserMessageAndShowsError() = runBlocking {
        val model = object : ChatModel {
            override val installed = true
            override suspend fun download(progress: (Int) -> Unit) = Unit
            override suspend fun reply(messages: List<ChatMessage>, rules: String): String = throw IOException("Za długi tekst")
        }
        val vm = viewModel(model)
        vm.input("Tekst")
        vm.send()
        val state = withTimeout(5_000) { vm.uiState.first { it.error != null } }
        assertEquals("Za długi tekst", state.error)
        assertFalse(state.busy)
        assertEquals(listOf("Tekst"), db.chatMessageDao().getAll().map { it.text })
    }

    @Test fun notePreviewUsesNestedDokuWikiListsWithoutMarkdownFence() {
        assertEquals(
            "**Spotkanie**\n      * Czas: 10:00\n        * Miejsce: Kraków",
            prepareResponseForNote("```markdown\n  * **Spotkanie**\n    * Czas: 10:00\n      * Miejsce: Kraków\n```"),
        )
    }

    private fun viewModel(model: ChatModel) = AiChatViewModel(
        db.chatMessageDao(), model, rules, repositories.notes, repositories.tags, SelectedDateStore(date), InMemoryConfig(),
    )
}
