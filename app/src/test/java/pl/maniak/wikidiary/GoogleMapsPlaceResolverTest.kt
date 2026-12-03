package pl.maniak.wikidiary

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.HttpURLConnection
import java.net.URL
import pl.maniak.wikidiary.feature.diary.data.GoogleMapsPlaceResolver
import pl.maniak.wikidiary.feature.diary.domain.GoogleMapsPlaceUrl
import pl.maniak.wikidiary.feature.diary.domain.VisitedPlace
import pl.maniak.wikidiary.feature.diary.domain.VisitedPlaceLookupException

@RunWith(RobolectricTestRunner::class)
class GoogleMapsPlaceResolverTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun shortMapsLinkResolvesThroughGoogleConsentRedirect() = runBlocking {
        val placeUrl =
            "https://www.google.com/maps/place/Z%C5%82ote+Tarasy/" +
                "@52.2289152,20.9911808/data=!3d52.2299538!4d21.0029753"
        val responses = ArrayDeque(
            listOf(
                RedirectResponse("https://maps.app.goo.gl/kMRiWGT5dBo5VTws9", 302,
                    placeUrl),
                RedirectResponse(placeUrl, 302, "https://consent.google.com/ml"),
                RedirectResponse("https://consent.google.com/ml", 303, placeUrl),
                RedirectResponse(placeUrl, 200, null),
            )
        )
        val visitedHosts = mutableListOf<String>()
        val resolver = GoogleMapsPlaceResolver(
            context = context,
            openConnection = { url ->
                visitedHosts += url.host
                responses.removeFirst()
            },
            reverseGeocode = { latitude, longitude ->
                assertEquals(52.2299538, latitude, 0.0000001)
                assertEquals(21.0029753, longitude, 0.0000001)
                "Złote Tarasy, Złota 59, Warszawa"
            },
        )

        assertEquals(
            VisitedPlace("Złote Tarasy", "Złote Tarasy, Złota 59, Warszawa"),
            resolver.resolve("https://maps.app.goo.gl/kMRiWGT5dBo5VTws9"),
        )
        assertEquals(
            listOf("maps.app.goo.gl", "www.google.com", "consent.google.com", "www.google.com"),
            visitedHosts,
        )
    }

    private class RedirectResponse(
        url: String,
        private val status: Int,
        private val location: String?,
    ) : HttpURLConnection(URL(url)) {
        override fun getResponseCode() = status

        override fun getHeaderField(name: String): String? =
            if (name.equals("Location", ignoreCase = true)) location else null

        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun connect() = Unit
    }

    @Test
    fun acceptsGoogleConsentHostInObservedRedirectChain() {
        listOf(
            "https://www.google.com/maps/place/Somewhere",
            "https://consent.google.com/ml",
        ).forEach { url ->
            assertEquals(true, GoogleMapsPlaceUrl.parse(url) != null)
        }
    }

    @Test
    fun resolvesPlaceNameAndReverseGeocodedAddressFromShortLink() = runBlocking {
        var coordinates: Pair<Double, Double>? = null
        val resolver = GoogleMapsPlaceResolver(
            context = context,
            resolveRedirect = {
                "https://www.google.com/maps/place/Oxygen+Residence/" +
                    "@52.2289152,20.9911808/data=!3d52.2345305!4d20.9842731"
            },
            reverseGeocode = { latitude, longitude ->
                coordinates = latitude to longitude
                "Wronia 45, 00-870 Warszawa"
            },
        )

        assertEquals(
            VisitedPlace("Oxygen Residence", "Oxygen Residence, Wronia 45, 00-870 Warszawa"),
            resolver.resolve("https://maps.app.goo.gl/2wrtkaZrBkUwkMX29"),
        )
        assertEquals(52.2345305 to 20.9842731, coordinates)
    }

    @Test
    fun rejectsRedirectOutsideGoogleMapsBeforeLookingUpAddress() = runBlocking {
        var lookedUpAddress = false
        val resolver = GoogleMapsPlaceResolver(
            context = context,
            resolveRedirect = { "https://example.com/maps/place/Somewhere/@1,2" },
            reverseGeocode = { _, _ ->
                lookedUpAddress = true
                "Address"
            },
        )

        assertThrows(VisitedPlaceLookupException::class.java) {
            runBlocking { resolver.resolve("https://maps.app.goo.gl/place") }
        }
        assertEquals(false, lookedUpAddress)
    }

    @Test
    fun rejectsPlaceLinksWithoutCoordinates() = runBlocking {
        val resolver = GoogleMapsPlaceResolver(
            context = context,
            resolveRedirect = { "https://www.google.com/maps/place/Oxygen+Residence" },
            reverseGeocode = { _, _ -> "Address" },
        )

        assertThrows(VisitedPlaceLookupException::class.java) {
            runBlocking { resolver.resolve("https://maps.app.goo.gl/place") }
        }
        Unit
    }
}
