package pl.maniak.wikidiary.feature.aichat

import android.content.SharedPreferences
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

const val BASE_AI_RULES =
    "Odpowiadaj po polsku, używając polskich znaków. Zachowuj daty, kwoty, nazwy i sens źródła. " +
        "Nie dopisuj faktów ani brakujących adresów. Wybieraj najważniejsze informacje."

const val DEFAULT_AI_RULES =
    "Przygotowuj notatki w DokuWiki. Używaj punktów i emotek pasujących do treści. " +
        "Linki Google Maps zapisuj jako [[adres|nazwa]], osoby jako [[:Community:imię nazwisko]]. " +
        "Nie dopisuj nazwy ani adresu, jeśli nie ma ich w tekście. " +
        "Nie dodawaj nagłówka dnia ani nazwy sekcji, aplikacja doda je przy eksporcie."

class AiRules(private val preferences: SharedPreferences) {
    private val current = MutableStateFlow(preferences.getString("rules", DEFAULT_AI_RULES) ?: DEFAULT_AI_RULES)
    val rules: StateFlow<String> = current

    suspend fun save(value: String) = withContext(Dispatchers.IO) {
        if (!preferences.edit().putString("rules", value).commit()) {
            throw IOException("Nie udało się zapisać reguł.")
        }
        current.value = value
    }
}
