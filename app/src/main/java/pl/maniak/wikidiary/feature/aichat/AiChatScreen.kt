package pl.maniak.wikidiary.feature.aichat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.unit.dp
import org.koin.androidx.compose.koinViewModel
import pl.maniak.wikidiary.core.util.formatDateString

@Composable
fun AiChatRoute(onSettings: () -> Unit, onPickDate: () -> Unit, viewModel: AiChatViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }
    var clipboardError by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    LaunchedEffect(Unit) { viewModel.refreshModel() }
    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) listState.animateScrollToItem(state.messages.lastIndex)
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Rozmowa jest zapisywana tylko na urządzeniu. Sprawdź fakty przed zapisaniem notatki.")
        if (!state.installed) {
            Text("Najpierw pobierz model w ustawieniach AI.")
            TextButton(onClick = onSettings) { Text("Ustawienia AI") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.messages, key = { it.id }) { message ->
                Text(if (message.isUser) "Ty" else "AI", style = MaterialTheme.typography.titleSmall)
                Text(message.text)
                if (!message.isUser) {
                    TextButton(onClick = { viewModel.prepareNote(message.text) }, enabled = !state.busy) {
                        Text("Dodaj jako notatkę")
                    }
                }
            }
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        OutlinedTextField(
            value = state.input,
            onValueChange = viewModel::input,
            label = { Text("Wiadomość lub tekst do podsumowania") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5,
            enabled = !state.busy,
        )
        clipboardError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row {
            TextButton(
                onClick = {
                    val text = clipboard.getText()?.text
                    if (text.isNullOrBlank()) {
                        clipboardError = "Schowek jest pusty."
                    } else {
                        viewModel.input(listOf(state.input, text).filter { it.isNotEmpty() }.joinToString("\n"))
                        clipboardError = null
                    }
                },
                enabled = !state.busy,
            ) { Text("Wklej tekst") }
            Button(onClick = viewModel::send, enabled = state.installed && !state.busy && state.input.isNotBlank()) {
                Text("Wyślij")
            }
        }
        Row {
            TextButton(onClick = viewModel::deleteLast, enabled = !state.busy && state.messages.isNotEmpty()) {
                Text("Usuń ostatnią")
            }
            TextButton(onClick = { confirmClear = true }, enabled = !state.busy && state.messages.isNotEmpty()) {
                Text("Nowa rozmowa")
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Usunąć rozmowę?") },
            text = { Text("Wiadomości zostaną usunięte z urządzenia. Zapisane notatki pozostaną bez zmian.") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; viewModel.clear() }) { Text("Usuń") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Anuluj") } },
        )
    }
    state.note?.let { note ->
        AlertDialog(
            onDismissRequest = viewModel::dismissNote,
            title = { Text("Dodaj notatkę") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Sprawdź treść. Data i sekcja zostaną dodane podczas eksportu.")
                    OutlinedTextField(
                        value = note, onValueChange = viewModel::editNote, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Treść notatki") }, minLines = 3, maxLines = 6, enabled = !state.busy,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.tags, key = { it.id }) { tag ->
                            FilterChip(
                                selected = tag.id == state.selectedTag?.id,
                                onClick = { viewModel.selectTag(tag) },
                                label = { Text(tag.name) },
                            )
                        }
                    }
                    if (state.tags.isEmpty()) Text("Brak tagów. Utwórz tag w Dzienniku.")
                    TextButton(onClick = onPickDate, enabled = !state.busy) {
                        Text("Data: ${formatDateString(state.date)}")
                    }
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = viewModel::saveNote,
                    enabled = !state.busy && state.selectedTag != null && note.isNotBlank(),
                ) { Text("Zapisz") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissNote, enabled = !state.busy) { Text("Anuluj") }
            },
        )
    }
}
