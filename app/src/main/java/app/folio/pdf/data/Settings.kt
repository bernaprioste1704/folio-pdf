package app.folio.pdf.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.folio.pdf.pdf.Pt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class Look { SYSTEM, LIGHT, DARK }

@Serializable
data class SavedSignature(val strokes: List<List<List<Float>>>, val aspect: Float) {
    val points get() = strokes.map { s -> s.map { Pt(it[0], it[1]) } }
}

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var look by mutableStateOf(runCatching { Look.valueOf(prefs.getString("look", null)!!) }.getOrDefault(Look.SYSTEM))
        private set
    var nightPages by mutableStateOf(prefs.getBoolean("nightPages", false))
        private set
    var signatures by mutableStateOf(
        runCatching { Json.decodeFromString<List<SavedSignature>>(prefs.getString("signatures", "[]")!!) }.getOrDefault(emptyList()),
    )
        private set
    var defaultHintHidden by mutableStateOf(prefs.getBoolean("defaultHintHidden", false))
        private set

    fun chooseLook(v: Look) { look = v; prefs.edit().putString("look", v.name).apply() }
    fun chooseNightPages(v: Boolean) { nightPages = v; prefs.edit().putBoolean("nightPages", v).apply() }
    fun hideDefaultHint() { defaultHintHidden = true; prefs.edit().putBoolean("defaultHintHidden", true).apply() }
    fun keepSignatures(v: List<SavedSignature>) {
        signatures = v
        prefs.edit().putString("signatures", Json.encodeToString(v)).apply()
    }
}
