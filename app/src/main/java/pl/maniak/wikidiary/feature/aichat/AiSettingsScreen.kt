package pl.maniak.wikidiary.feature.aichat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.koin.androidx.compose.koinViewModel

@Composable
fun AiSettingsRoute(viewModel: AiSettingsViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsState()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Model lokalny", style = MaterialTheme.typography.titleMedium)
        Text("Qwen2.5 1.5B, około 1,6 GB. Internet jest potrzebny tylko do pobrania modelu.")
        if (state.installed) Text("Model jest pobrany.")
        else Button(onClick = viewModel::download, enabled = !state.busy) { Text("Pobierz model") }
        if (state.downloading) {
            Text("Pobieranie: ${state.progress}%")
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Text("Stałe zasady", style = MaterialTheme.typography.titleMedium)
        Text(BASE_AI_RULES)
        Text("Dodatkowe reguły są dołączane do każdej odpowiedzi i przechowywane lokalnie.")
        OutlinedTextField(
            value = state.rules, onValueChange = viewModel::editRules,
            modifier = Modifier.fillMaxWidth(), label = { Text("Dodatkowe reguły") },
            minLines = 6, enabled = !state.busy,
        )
        Button(onClick = viewModel::saveRules, enabled = !state.busy) { Text("Zapisz reguły") }
        if (state.saved) Text("Zapisano reguły.")
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
