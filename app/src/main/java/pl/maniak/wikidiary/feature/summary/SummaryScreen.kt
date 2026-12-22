package pl.maniak.wikidiary.feature.summary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import org.koin.androidx.compose.koinViewModel
import pl.maniak.wikidiary.core.util.formatDateString

@Composable
fun SummaryRoute(onPickDate: () -> Unit, onClose: () -> Unit, viewModel: SummaryViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsState()
    LaunchedEffect(viewModel) {
        viewModel.uiState.first { it.saved }
        onClose()
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("Podsumowanie offline (eksperymentalne)", style = MaterialTheme.typography.headlineSmall) }
        item {
            Text("Tekst jest przetwarzany na urządzeniu. Model wymaga jednorazowego pobrania (około 1,6 GB).")
        }
        if (!state.installed) item {
            Button(onClick = viewModel::download, enabled = !state.busy) { Text("Pobierz model") }
        }
        state.status?.let { status -> item { Text(status); LinearProgressIndicator(Modifier.fillMaxWidth()) } }
        state.error?.let { error -> item { Text(error, color = MaterialTheme.colorScheme.error) } }
        item {
            OutlinedTextField(
                value = state.input, onValueChange = viewModel::input, label = { Text("Tekst do podsumowania") },
                modifier = Modifier.fillMaxWidth(), minLines = 4, maxLines = 8, enabled = !state.busy,
            )
        }
        item {
            Button(onClick = viewModel::generate, enabled = state.installed && state.input.isNotBlank() && !state.busy) {
                Text("Przygotuj podsumowanie")
            }
        }
        if (state.hasResult) {
            item {
                Text("Porównaj wynik z tekstem powyżej. Model może pominąć ważne informacje lub ich kontekst.")
                OutlinedTextField(
                    value = state.result, onValueChange = viewModel::result, label = { Text("Notatka") },
                    modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 8, enabled = !state.busy,
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.tags, key = { it.id }) { tag ->
                        FilterChip(
                            selected = tag.id == state.tag?.id, onClick = { viewModel.tag(tag) },
                            label = { Text(tag.name) }, enabled = !state.busy,
                        )
                    }
                }
                if (state.tags.isEmpty()) Text("Brak tagów. Utwórz tag w Dzienniku.")
            }
            item {
                TextButton(onClick = onPickDate, enabled = !state.busy) { Text("Data: ${formatDateString(state.date)}") }
                Button(onClick = viewModel::save, enabled = !state.busy && state.tag != null && state.result.isNotBlank()) {
                    Text("Zapisz notatkę")
                }
            }
        }
        item { TextButton(onClick = onClose, enabled = !state.busy) { Text("Zamknij") } }
    }
}
