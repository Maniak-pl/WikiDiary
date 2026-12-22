package pl.maniak.wikidiary.feature.summary

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import pl.maniak.wikidiary.feature.aichat.ChatMessage
import pl.maniak.wikidiary.feature.aichat.BASE_AI_RULES

interface ChatModel {
    val installed: Boolean
    suspend fun download(progress: (Int) -> Unit)
    suspend fun reply(messages: List<ChatMessage>, rules: String): String
}

interface SummaryModel {
    val installed: Boolean
    suspend fun download(progress: (Int) -> Unit)
    suspend fun summarize(text: String, progress: (Int, Int) -> Unit): List<String>
}

class LocalModel(private val context: Context) : SummaryModel, ChatModel {
    private val file = File(context.filesDir, "summary-qwen-1.5b.task")
    private val mutex = Mutex()
    override val installed: Boolean get() = file.isFile && file.length() == MODEL_SIZE

    override suspend fun download(progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        mutex.withLock { if (!installed) downloadFile(progress) }
    }

    private suspend fun downloadFile(progress: (Int) -> Unit) {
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
                            currentCoroutineContext().ensureActive()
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

    override suspend fun summarize(text: String, progress: (Int, Int) -> Unit): List<String> =
        withContext(Dispatchers.Default) {
            mutex.withLock {
                if (!installed) throw IOException("Najpierw pobierz model.")
                val options = LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(file.absolutePath)
                    .setMaxTokens(1280)
                    .setPreferredBackend(LlmInference.Backend.CPU)
                    .build()
                LlmInference.createFromOptions(context, options).use { engine ->
                    val candidates = sourceFragments(text).flatMap { fragment ->
                        splitInput(fragment) { chunk ->
                            engine.sizeInTokens(summaryPrompt(listOf(chunk))) <= 950
                        }
                    }
                    val batches = mutableListOf<List<String>>()
                    var batch = mutableListOf<String>()
                    for (candidate in candidates) {
                        if (batch.size == 30 || engine.sizeInTokens(summaryPrompt(batch + candidate)) > 950) {
                            if (batch.isEmpty()) throw IOException("Fragment tekstu jest zbyt długi dla modelu.")
                            batches += batch
                            batch = mutableListOf()
                        }
                        batch += candidate
                    }
                    if (batch.isNotEmpty()) batches += batch
                    batches.flatMapIndexed { index, fragments ->
                        ensureActive()
                        progress(index + 1, batches.size)
                        selectFragments(fragments, engine.generateResponse(summaryPrompt(fragments)))
                    }
                }
            }
        }

    override suspend fun reply(messages: List<ChatMessage>, rules: String): String = withContext(Dispatchers.Default) {
        mutex.withLock {
            if (!installed) throw IOException("Najpierw pobierz model w ustawieniach AI.")
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(file.absolutePath)
                .setMaxTokens(1280)
                .setPreferredBackend(LlmInference.Backend.CPU)
                .build()
            LlmInference.createFromOptions(context, options).use { engine ->
                val prompt = chatPrompt(messages, rules)
                if (engine.sizeInTokens(prompt) > 950) {
                    throw IOException("Rozmowa i reguły są zbyt długie dla modelu. Rozpocznij nową rozmowę lub skróć reguły.")
                }
                engine.generateResponse(prompt).trim().ifBlank {
                    throw IOException("Model nie zwrócił odpowiedzi.")
                }
            }
        }
    }

    internal fun chatPrompt(messages: List<ChatMessage>, rules: String): String = buildString {
        append("<|im_start|>system\n")
        append(BASE_AI_RULES)
        append('\n')
        append(rules)
        append("<|im_end|>\n")
        messages.forEach { message ->
            append(if (message.isUser) "<|im_start|>user\n" else "<|im_start|>assistant\n")
            append(message.text)
            append("<|im_end|>\n")
        }
        append("<|im_start|>assistant\n")
    }

    companion object {
        private const val MODEL_SIZE = 1597913616L
        private const val MODEL_SHA256 = "8d867a7c93a6acf2892f08e0174e2f6f351ad256b7e3cfb6d6cd9c89794b42e0"
        private const val MODEL_URL = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/60257f9f1d00ca1f24cc5ce3b829b4139be1ca2b/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task"
    }
}

internal fun sourceFragments(text: String): List<String> =
    text.split(Regex("\\n+|(?<=[.!?])\\s+(?=[\\p{Lu}])"))
        .map(String::trim)
        .filter(String::isNotEmpty)

private fun summaryPrompt(fragments: List<String>): String =
    "Wybierz najważniejsze fragmenty. Zwróć tylko ich numery oddzielone przecinkami, " +
        "bez żadnych innych słów. Zachowaj numery fragmentów z datami i kwotami.\n" +
        fragments.mapIndexed { index, fragment -> "${index + 1}. $fragment" }.joinToString("\n") +
        "\nNumery:"

internal fun selectFragments(fragments: List<String>, response: String): List<String> {
    val value = response.trim().removePrefix("[").removeSuffix("]").trim()
    if (!value.matches(Regex("\\d+(?:\\s*[,;]\\s*\\d+)*"))) {
        throw IOException("Model nie wskazał fragmentów tekstu. Spróbuj ponownie.")
    }
    val indices = value.split(Regex("\\s*[,;]\\s*")).map {
        val index = it.toIntOrNull()
        if (index == null || index !in 1..fragments.size) {
            throw IOException("Model wskazał nieprawidłowy fragment tekstu. Spróbuj ponownie.")
        }
        index - 1
    }
    val selected = indices.toMutableSet()
    fragments.forEachIndexed { index, fragment ->
        if (importantNumber.containsMatchIn(fragment)) selected += index
    }
    selected.toList().forEach { index ->
        if (index > 0 && fragments[index].startsWith("### ") &&
            fragments[index - 1].length <= 80 && !fragments[index - 1].endsWith(".")
        ) {
            selected += index - 1
        }
        if (index + 1 < fragments.size && fragments[index + 1].startsWith("### ") &&
            fragments[index].length <= 80 && !fragments[index].endsWith(".")
        ) {
            selected += index + 1
        }
    }
    return selected.sorted().map(fragments::get)
}

private val importantNumber = Regex(
    """(?i)(?<![\w/])(?:\d{1,2}[.\/-]\d{1,2}[.\/-]\d{2,4}|\d{1,2}:\d{2}|\d{1,2}\s+(?:stycznia|lutego|marca|kwietnia|maja|czerwca|lipca|sierpnia|września|października|listopada|grudnia)|\d+(?:[,.]\d+)?\s*(?:zł|zl|pln|eur|usd))(?!\w)"""
)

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
