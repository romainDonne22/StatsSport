package fr.statsport.app.core

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

private val Context.settingsStore by preferencesDataStore(name = "sportdata")

/**
 * Point d'entrée unique vers le cœur Python :
 * - persiste la clé API et les dates (DataStore)
 * - garantit que `core.configure()` est appelée avant chaque lecture
 * - pousse les appels bloquants sur un thread de fond
 */
class Repository(private val context: Context) {

    private val store = context.settingsStore
    private val pKey = stringPreferencesKey("api_key")
    private val pStart = stringPreferencesKey("start_date")
    private val pEnd = stringPreferencesKey("end_date")

    /** Dossier privé de l'app : base SQLite + fichiers bruts y restent. */
    val dataDir: String = File(context.filesDir, "sportdata").absolutePath

    /** Incrémenté après un import / un calcul de stats : les pages se rechargent. */
    val version = MutableStateFlow(0)

    val currentKey = MutableStateFlow("")

    init {
        CoroutineScope(Dispatchers.IO).launch {
            val p = store.data.first()
            currentKey.value = p[pKey].orEmpty()
        }
    }

    suspend fun readSettings(): Triple<String, String, String> {
        val p = store.data.first()
        val today = LocalDate.now()
        val k = p[pKey].orEmpty()
        currentKey.value = k
        return Triple(
            k,
            p[pStart] ?: today.minusYears(5).toString(),
            p[pEnd] ?: today.toString(),
        )
    }

    suspend fun saveSettings(key: String, start: String, end: String) {
        currentKey.value = key
        store.edit {
            it[pKey] = key
            it[pStart] = start
            it[pEnd] = end
        }
    }

    private fun ensure() {
        PythonCore.call("configure", dataDir, currentKey.value)
    }

    /** Lecture courte d'une fonction du cœur (thread de fond). Retourne le JSON. */
    suspend fun json(method: String, vararg args: Any?): String =
        withContext(Dispatchers.IO) {
            ensure()
            PythonCore.call(method, *args)
        }

    /**
     * Téléchargement Garmin + import en base (comme le bouton unique de
     * l'app Streamlit). `onProgress(fraction, label)` est appelé depuis le
     * thread Python : ne le consommer que via un StateFlow.
     */
    suspend fun downloadImport(
        start: String, end: String, force: Boolean,
        onProgress: (dlFrac: Float, dlLabel: String, imFrac: Float, imLabel: String) -> Unit,
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        if (currentKey.value.isBlank()) {
            error("Clé API Garmin manquante : collez-la dans l'onglet ⚙️ Import")
        }
        ensure()
        var currentDlFrac = 0f
        var currentDlLabel = "Téléchargement en cours…"
        var currentImFrac = 0f
        var currentImLabel = "En attente de l'importation…"

        val dlProgress: (Number, Number, String) -> Unit = { done, total, label ->
            val d = done.toFloat()
            val t = total.toFloat()
            currentDlFrac = if (t > 0f) d / t else 0f
            currentDlLabel = "Téléchargement : $label"
            onProgress(currentDlFrac, currentDlLabel, currentImFrac, currentImLabel)
        }
        val dl = PythonCore.call("download", start, end, force, dlProgress)
        currentDlFrac = 1f
        currentDlLabel = "Téléchargement : terminé"
        onProgress(currentDlFrac, currentDlLabel, currentImFrac, currentImLabel)

        val imProgress: (Number, Number, String) -> Unit = { inBase, total, label ->
            val b = inBase.toFloat()
            val t = total.toFloat()
            currentImFrac = if (t > 0f) b / t else 0f
            currentImLabel = label
            onProgress(currentDlFrac, currentDlLabel, currentImFrac, currentImLabel)
        }
        val im = PythonCore.call("import_raw", imProgress)
        dl to im
    }

    /** Recalcul des tables stats_* (le plus long). Retourne le JSON du résumé. */
    suspend fun calcStats(onLabel: (String) -> Unit): String =
        withContext(Dispatchers.IO) {
            ensure()
            val progress: (Number, Number, String) -> Unit = { _, _, label -> onLabel(label) }
            PythonCore.call("calculate_stats", progress)
        }

    /** Vide entièrement la base SQLite locale. */
    suspend fun clearDb(): String =
        withContext(Dispatchers.IO) {
            ensure()
            PythonCore.call("clear_db")
        }

    fun refresh() {
        version.update { it + 1 }
    }
}
