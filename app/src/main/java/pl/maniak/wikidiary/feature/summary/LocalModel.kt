package pl.maniak.wikidiary.feature.summary

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

interface SummaryModel {
    val installed: Boolean
    suspend fun download(progress: (Int) -> Unit)
    suspend fun summarize(text: String, progress: (Int, Int) -> Unit): String
}

class LocalModel(private val context: Context) : SummaryModel {
    private val file = File(context.filesDir, "summary-qwen-1.5b.task")
    override val installed: Boolean get() = file.isFile && file.length() == MODEL_SIZE

    override suspend fun download(progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val temp = File(context.filesDir, "summary-qwen.download")
        try {
            var url = URL(MODEL_URL)
            var connection: HttpURLConnection? = null
            for (redirect in 0..5) {
                if (url.protocol != "https" || !(url.host == "huggingface.co" ||
                        url.host.endsWith(".hf.co") || url.host.endsWith(".huggingface.co"))) {
                    throw IOException("Nieprawidłowy adres pobierania modelu.")
                }
                val request = url.openConnection() as HttpURLConnection
                request.instanceFollowRedirects = false
                request.connectTimeout = 30_000
                request.readTimeout = 30_000
                if (request.responseCode in 300..399) {
                    val location = request.getHeaderField("Location")
                    request.disconnect()
                    if (location == null) throw IOException("Brak adresu przekierowania.")
                    url = URL(url, location)
                } else {
                    connection = request
                    break
                }
            }
            val request = connection ?: throw IOException("Zbyt wiele przekierowań pobierania modelu.")
            try {
                if (request.responseCode != 200) throw IOException("Nie udało się pobrać modelu: HTTP ${request.responseCode}.")
                val digest = MessageDigest.getInstance("SHA-256")
                var count = 0L
                request.inputStream.buffered().use { input ->
                    temp.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            count += n
                            if (count > MODEL_SIZE) throw IOException("Plik modelu ma nieprawidłowy rozmiar.")
                            digest.update(buffer, 0, n)
                            output.write(buffer, 0, n)
                            progress((count * 100 / MODEL_SIZE).toInt())
                        }
                    }
                }
                if (count != MODEL_SIZE || digest.digest().joinToString("") { "%02x".format(it) } != MODEL_SHA256) {
                    throw IOException("Weryfikacja pliku modelu nie powiodła się.")
                }
                if (!temp.renameTo(file)) throw IOException("Nie udało się zapisać modelu.")
            } finally {
                request.disconnect()
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    override suspend fun summarize(text: String, progress: (Int, Int) -> Unit): String = withContext(Dispatchers.Default) {
        if (!installed) throw IOException("Najpierw pobierz model.")
        val options = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(file.absolutePath)
            .setMaxTokens(1280)
            .setPreferredBackend(LlmInference.Backend.CPU)
            .build()
        LlmInference.createFromOptions(context, options).use { engine ->
            val chunks = splitInput(text) { chunk ->
                engine.sizeInTokens(summaryPrompt(chunk)) <= 950
            }
            chunks.mapIndexed { index, chunk ->
                ensureActive()
                progress(index + 1, chunks.size)
                engine.generateResponse(summaryPrompt(chunk)).trim().ifBlank {
                    throw IOException("Model nie zwrócił podsumowania.")
                }
            }.joinToString("\n\n")
        }
    }

    companion object {
        private const val MODEL_SIZE = 1597913616L
        private const val MODEL_SHA256 = "8d867a7c93a6acf2892f08e0174e2f6f351ad256b7e3cfb6d6cd9c89794b42e0"
        private const val MODEL_URL = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/60257f9f1d00ca1f24cc5ce3b829b4139be1ca2b/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task"
    }
}

private fun summaryPrompt(text: String): String =
    "Podsumuj po polsku poniższy tekst w kilku krótkich zdaniach. " +
        "Uwzględnij wyłącznie informacje z tekstu.\n\n$text"

internal fun splitInput(text: String, fits: (String) -> Boolean = { true }): List<String> {
    val result = mutableListOf<String>()
    var remaining = text.trim()
    while (remaining.isNotEmpty()) {
        var end = minOf(remaining.length, 1200)
        if (end < remaining.length && Character.isLowSurrogate(remaining[end])) end--
        while (!fits(remaining.substring(0, end))) {
            end /= 2
            if (end < 1) throw IOException("Nie udało się podzielić tekstu dla modelu.")
            if (Character.isLowSurrogate(remaining[end])) end--
            if (end < 1) throw IOException("Nie udało się podzielić tekstu dla modelu.")
        }
        if (end < remaining.length) {
            val boundary = (end - 1 downTo end / 2).firstOrNull { remaining[it].isWhitespace() }
            if (boundary != null && boundary > 0 && fits(remaining.substring(0, boundary))) end = boundary
        }
        val chunk = remaining.substring(0, end).trim()
        if (chunk.isNotEmpty()) result += chunk
        remaining = remaining.substring(end).trimStart()
    }
    return result
}
