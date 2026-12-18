package pl.maniak.wikidiary.feature.brickset

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import java.util.UUID
import kotlinx.coroutines.flow.first
import org.koin.androidx.compose.koinViewModel
import pl.maniak.wikidiary.core.util.formatDateString

@Composable
fun BricksetRoute(
    initialQuery: String,
    onPickDate: () -> Unit,
    onClose: () -> Unit,
    viewModel: BricksetViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val sessionId = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(sessionId) {
        viewModel.open(initialQuery, sessionId)
        viewModel.uiState.first { it.saved }
        onClose()
    }
    val enabled = !state.saving && !state.saved
    val selected = state.selected
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("🧱 Brickset", style = MaterialTheme.typography.headlineSmall) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = viewModel::changeQuery,
                    label = { Text("Numer zestawu") },
                    singleLine = true,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = viewModel::search, enabled = enabled && !state.loading) { Text("Szukaj") }
            }
        }
        if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        state.error?.let { error -> item { Text(error, color = MaterialTheme.colorScheme.error) } }
        if (selected == null) {
            if (state.searched && state.results.isEmpty()) item { Text("Nie znaleziono zestawu.") }
            items(state.results, key = { it.url }) { model ->
                ElevatedCard(onClick = { viewModel.select(model) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AsyncImage(model = model.imageUrl, contentDescription = model.name, contentScale = ContentScale.Fit, modifier = Modifier.size(80.dp))
                        Column { Text("${model.number}-${model.variant}", style = MaterialTheme.typography.titleMedium); Text(model.name) }
                    }
                }
            }
        } else {
            val model = selected
            item {
                TextButton(onClick = { viewModel.select(null) }, enabled = enabled) { Text("Wybierz inny zestaw") }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AsyncImage(model = model.imageUrl, contentDescription = model.name, contentScale = ContentScale.Fit, modifier = Modifier.size(100.dp))
                    Text("${model.number}-${model.variant} - ${model.name}")
                }
                if (model.imageUrl == null) Text("Brickset nie udostępnia zdjęcia tego zestawu.")
            }
            item { Text("Tag", style = MaterialTheme.typography.titleMedium) }
            item {
                if (state.tags.isEmpty()) Text("Brak tagów. Utwórz tag w Dzienniku.")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.tags, key = { it.id }) { tag ->
                        FilterChip(
                            selected = tag.id == state.tag?.id,
                            onClick = { viewModel.selectTag(tag) },
                            label = { Text(tag.name) },
                            enabled = enabled,
                        )
                    }
                }
            }
            item {
                TextButton(onClick = onPickDate, enabled = enabled) { Text("Data: ${formatDateString(state.date)}") }
                Text("Podgląd notatki", style = MaterialTheme.typography.titleMedium)
                if (model.imageUrl != null) Text(BricksetNote.content(model))
            }
            item {
                Button(
                    onClick = viewModel::save,
                    enabled = enabled && state.tag != null && model.imageUrl != null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (state.saving) "Zapisywanie…" else "Zapisz model") }
            }
        }
        item { TextButton(onClick = onClose, enabled = !state.saving) { Text("Zamknij") } }
    }
}
