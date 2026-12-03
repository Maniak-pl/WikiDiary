package pl.maniak.wikidiary.feature.diary.domain

import java.io.IOException
import java.net.URI

data class VisitedPlace(
    val name: String,
    val address: String,
)

fun interface VisitedPlaceResolver {
    suspend fun resolve(url: String): VisitedPlace
}

class VisitedPlaceLookupException(message: String, cause: Throwable? = null) : IOException(message, cause)

object GoogleMapsPlaceUrl {
    private val allowedHosts = setOf(
        "goo.gl",
        "maps.app.goo.gl",
        "google.com",
        "www.google.com",
        "maps.google.com",
        "consent.google.com",
    )

    fun parse(value: String): URI? {
        val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            host !in allowedHosts ||
            uri.userInfo != null
        ) {
            return null
        }
        return uri
    }

    fun isPlaceLink(value: String): Boolean {
        val uri = parse(value) ?: return false
        return when (uri.host.lowercase()) {
            "maps.app.goo.gl", "goo.gl" -> uri.path.isNotBlank()
            else -> uri.path.startsWith("/maps/place/")
        }
    }
}
