package pl.maniak.wikidiary.feature.diary.data

import android.content.Context
import android.location.Geocoder
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pl.maniak.wikidiary.feature.diary.domain.GoogleMapsPlaceUrl
import pl.maniak.wikidiary.feature.diary.domain.VisitedPlace
import pl.maniak.wikidiary.feature.diary.domain.VisitedPlaceLookupException
import pl.maniak.wikidiary.feature.diary.domain.VisitedPlaceResolver

class GoogleMapsPlaceResolver(
    private val context: Context,
    private val openConnection: (URL) -> HttpURLConnection = {
        it.openConnection() as HttpURLConnection
    },
    private val resolveRedirect: (String) -> String = {
        followRedirects(it, openConnection)
    },
    private val reverseGeocode: (Double, Double) -> String = { latitude, longitude ->
        reverseGeocode(context, latitude, longitude)
    },
) : VisitedPlaceResolver {
    override suspend fun resolve(url: String): VisitedPlace = withContext(Dispatchers.IO) {
        try {
            resolvePlace(url)
        } catch (exception: VisitedPlaceLookupException) {
            throw exception
        } catch (exception: IOException) {
            throw VisitedPlaceLookupException(
                "Nie udało się połączyć z Google Maps. Sprawdź połączenie z internetem.",
                exception,
            )
        }
    }

    private fun resolvePlace(url: String): VisitedPlace {
        val input = GoogleMapsPlaceUrl.parse(url)
            ?.takeIf { GoogleMapsPlaceUrl.isPlaceLink(url) }
            ?: throw VisitedPlaceLookupException("Wklej prawidłowy link miejsca z Google Maps.")
        val destination = GoogleMapsPlaceUrl.parse(resolveRedirect(input.toString()))
            ?: throw VisitedPlaceLookupException("Link Google Maps prowadzi poza Mapy Google.")
        val place = parsePlace(destination)
        val address = try {
            reverseGeocode(place.latitude, place.longitude)
        } catch (exception: VisitedPlaceLookupException) {
            throw exception
        } catch (exception: IOException) {
            throw VisitedPlaceLookupException(
                "Nie udało się odczytać adresu miejsca. Sprawdź połączenie z internetem.",
                exception,
            )
        }.trim()
        if (address.isBlank()) {
            throw VisitedPlaceLookupException("Nie udało się odczytać adresu tego miejsca.")
        }

        return VisitedPlace(
            name = cleanWikiText(place.name),
            address = cleanWikiText(if (address.startsWith(place.name, ignoreCase = true)) {
                address
            } else {
                "${place.name}, $address"
            }),
        )
    }

    private fun parsePlace(uri: URI): PlaceCoordinates {
        val name = uri.path
            .split('/')
            .firstOrNull { it == "place" }
            ?.let { marker -> uri.path.substringAfter("$marker/").substringBefore('/') }
            ?.let { java.net.URLDecoder.decode(it.replace("+", "%2B"), Charsets.UTF_8.name()).replace("+", " ") }
            ?.takeIf(String::isNotBlank)
            ?: throw VisitedPlaceLookupException("Nie udało się odczytać nazwy miejsca z linku.")

        val coordinates = COORDINATE_PATTERNS.firstNotNullOfOrNull { pattern ->
            pattern.find(uri.toString())?.let { match ->
                match.groupValues[1].toDoubleOrNull() to match.groupValues[2].toDoubleOrNull()
            }?.takeIf { (lat, lon) -> lat != null && lon != null }
        } ?: throw VisitedPlaceLookupException("Link nie zawiera współrzędnych miejsca.")
        val latitude = requireNotNull(coordinates.first)
        val longitude = requireNotNull(coordinates.second)
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) {
            throw VisitedPlaceLookupException("Link zawiera nieprawidłowe współrzędne.")
        }
        return PlaceCoordinates(name, latitude, longitude)
    }

    private data class PlaceCoordinates(
        val name: String,
        val latitude: Double,
        val longitude: Double,
    )

    companion object {
        private val COORDINATE_PATTERNS = listOf(
            Regex("!3d(-?\\d+(?:\\.\\d+)?)!4d(-?\\d+(?:\\.\\d+)?)"),
            Regex("@(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)"),
        )
        private const val MAX_REDIRECTS = 8
        private const val TIMEOUT_MS = 15_000
        private const val USER_AGENT = "WikiDiary/1.0 (visited places)"

        private fun followRedirects(
            initialUrl: String,
            openConnection: (URL) -> HttpURLConnection,
        ): String {
            var current = initialUrl
            repeat(MAX_REDIRECTS) {
                val uri = GoogleMapsPlaceUrl.parse(current)
                    ?: throw VisitedPlaceLookupException("Link Google Maps prowadzi poza Mapy Google.")
                val connection = openConnection(URL(uri.toString()))
                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = TIMEOUT_MS
                    connection.readTimeout = TIMEOUT_MS
                    connection.instanceFollowRedirects = false
                    connection.setRequestProperty("User-Agent", USER_AGENT)
                    val status = connection.responseCode
                    if (status in 300..399) {
                        val location = connection.getHeaderField("Location")
                            ?: throw VisitedPlaceLookupException("Google Maps zwrócił nieprawidłowe przekierowanie.")
                        current = uri.resolve(location).toString()
                    } else if (status in 200..299) {
                        return uri.toString()
                    } else {
                        throw VisitedPlaceLookupException("Google Maps zwrócił błąd HTTP $status.")
                    }
                } finally {
                    connection.disconnect()
                }
            }
            throw VisitedPlaceLookupException("Link Google Maps zawiera zbyt wiele przekierowań.")
        }

        private fun reverseGeocode(context: Context, latitude: Double, longitude: Double): String {
            if (!Geocoder.isPresent()) {
                throw VisitedPlaceLookupException("Geokoder nie jest dostępny na tym urządzeniu.")
            }
            @Suppress("DEPRECATION")
            val result = Geocoder(context, Locale.getDefault())
                .getFromLocation(latitude, longitude, 1)
                ?.firstOrNull()
                ?.getAddressLine(0)
            return result ?: throw VisitedPlaceLookupException("Geokoder nie zwrócił adresu miejsca.")
        }

        private fun cleanWikiText(value: String): String =
            value.replace(Regex("[\\r\\n\\t]+"), " ")
                .replace("[", "(")
                .replace("]", ")")
                .replace("|", "/")
                .trim()
    }
}
