package pl.maniak.wikidiary.feature.brickset

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

data class BricksetModel(
    val number: String,
    val variant: Int,
    val name: String,
    val url: String,
    val imageUrl: String?,
)

interface BricksetSearch {
    suspend fun search(number: String, apiKey: String): List<BricksetModel>
}

class BricksetApi : BricksetSearch {
    override suspend fun search(number: String, apiKey: String): List<BricksetModel> = withContext(Dispatchers.IO) {
        val params = JSONObject().put("query", number).put("pageSize", 500)
        val fields = mapOf("apiKey" to apiKey, "userHash" to "", "params" to params.toString())
        val body = fields.entries.joinToString("&") { (name, value) ->
            "${URLEncoder.encode(name, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
        }
        val connection = URL("https://brickset.com/api/v3.asmx/getSets").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode !in 200..299) {
                throw IOException("Brickset zwrócił błąd HTTP ${connection.responseCode}.")
            }
            parseBricksetResponse(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }, number)
        } finally {
            connection.disconnect()
        }
    }
}

internal fun parseBricksetResponse(body: String, query: String): List<BricksetModel> {
    try {
        val json = JSONObject(body)
        if (json.optString("status") != "success") {
            throw IOException("Brickset odrzucił zapytanie. Sprawdź klucz API lub limit zapytań.")
        }
        val sets = json.getJSONArray("sets")
        return (0 until sets.length()).mapNotNull { index ->
            val item = sets.getJSONObject(index)
            val number = item.getString("number")
            val variant = item.getInt("numberVariant")
            val fullNumber = "$number-$variant"
            if (!number.equals(query, true) && !fullNumber.equals(query, true)) return@mapNotNull null
            val name = item.getString("name").trim()
            val url = item.getString("bricksetURL")
            val imageUrl = item.optJSONObject("image")?.optString("imageURL")
                ?.takeIf { it.isNotBlank() && isSafeUrl(it, "images.brickset.com") && URI(it).rawQuery == null }
            if (!Regex("[A-Za-z0-9]+").matches(number) || variant < 1 ||
                name.isBlank() || name.any { it in "[]{}|\n\r" } ||
                !isSafeUrl(url, "brickset.com") || !URI(url).path.startsWith("/sets/")
            ) throw IOException("Brickset zwrócił nieprawidłowe dane zestawu.")
            BricksetModel(number, variant, name, url, imageUrl)
        }
    } catch (exception: JSONException) {
        throw IOException("Nie udało się odczytać odpowiedzi Brickset.", exception)
    } catch (exception: IllegalArgumentException) {
        throw IOException("Brickset zwrócił nieprawidłowe dane zestawu.", exception)
    }
}

private fun isSafeUrl(value: String, host: String): Boolean = try {
    val uri = URI(value)
    uri.scheme == "https" && uri.host.equals(host, ignoreCase = true) &&
        uri.userInfo == null && uri.port == -1 && uri.fragment == null && value.none { it in "[]{}| \n\r" }
} catch (_: IllegalArgumentException) {
    false
} catch (_: java.net.URISyntaxException) {
    false
}

internal object BricksetNote {
    fun content(model: BricksetModel): String =
        "Dodano nowy model do kolekcji [[${model.url}|Lego ${model.number} - ${model.name}]]" +
            "\n\n{{ ${requireNotNull(model.imageUrl)}?200 }}"

    fun split(content: String): Pair<String, String?> {
        val marker = "\n\n{{ https://images.brickset.com/"
        val index = content.lastIndexOf(marker)
        if (index < 0 || !content.endsWith("?200 }}")) return content to null
        val attachment = content.substring(index + 2)
        val url = attachment.removePrefix("{{ ").removeSuffix("?200 }}")
        if (!isSafeUrl(url, "images.brickset.com")) return content to null
        return content.substring(0, index) to attachment
    }
}
