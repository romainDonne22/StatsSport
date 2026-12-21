package fr.statsport.app.ui

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.statsport.app.core.Models
import fr.statsport.app.core.Repository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter

private const val IS_TEST_MODE = true

/**
 * Onglet ⚙️ Import : un seul bouton « Télécharger + importer » (l'import en
 * base se lance automatiquement à la fin du téléchargement), puis le bouton
 * « Calculer les stats ». Les données restent dans le dossier privé de l'app.
 */
@Composable
fun ImportScreen(repo: Repository) {
    val context = LocalContext.current
    val activity = context as? Activity
    DisposableEffect(activity) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val settings by produceState<Triple<String, String, String>?>(initialValue = null) {
        value = repo.readSettings()
    }
    var apiKey by rememberSaveable { mutableStateOf("") }
    var start by rememberSaveable { mutableStateOf("") }
    var end by rememberSaveable { mutableStateOf("") }
    var inited by rememberSaveable { mutableStateOf(false) }
    val s = settings
    if (s != null && !inited) {
        apiKey = s.first
        start = s.second
        end = s.third
        inited = true
    }

    var force by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var statsBusy by remember { mutableStateOf(false) }

    val dlProgressFlow = remember { MutableStateFlow(0f to "") }
    val imProgressFlow = remember { MutableStateFlow(0f to "") }
    val dlState by dlProgressFlow.collectAsState()
    val imState by imProgressFlow.collectAsState()
    val (dlFrac, dlLabel) = dlState
    val (imFrac, imLabel) = imState

    var messages by remember { mutableStateOf<List<String>>(emptyList()) }
    var statsMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val statsInfo by produceState<fr.statsport.app.core.StatsInfo?>(initialValue = null) {
        try {
            value = Models.statsInfo(repo.json("stats_info"))
        } catch (e: Exception) {
            value = null
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("⬇️ Import Garmin (API)", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Télécharge VOS activités depuis Garmin Connect et les stocke sur ce " +
                "téléphone (dossier privé de l'application). Rien ne part sur un serveur.",
            style = MaterialTheme.typography.bodySmall,
        )

        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            label = { Text("Clé API Garmin (GCDC…)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = start, onValueChange = { start = it },
                label = { Text("Début (aaaa-mm-jj)") },
                singleLine = true, modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = end, onValueChange = { end = it },
                label = { Text("Fin") },
                singleLine = true, modifier = Modifier.weight(1f),
            )
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(checked = force, onCheckedChange = { force = it })
            Text("Re-télécharger les fichiers existants",
                style = MaterialTheme.typography.bodyMedium)
        }

        if (apiKey.isBlank()) {
            Text("⚠️ Téléchargement indisponible sans clé d'API.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }

        Button(
            onClick = {
                if (busy || apiKey.isBlank()) return@Button
                busy = true
                messages = emptyList()
                scope.launch {
                    try {
                        repo.saveSettings(apiKey.trim(), start.trim(), end.trim())
                        val (dlJson, imJson) = repo.downloadImport(
                            start.trim(), end.trim(), force,
                            onProgress = { dlF, dlL, imF, imL ->
                                dlProgressFlow.update { dlF to dlL }
                                imProgressFlow.update { imF to imL }
                            }
                        )
                        val dl = Models.dl(dlJson)
                        val im = Models.im(imJson)
                        val msgs = StringBuilder()
                        if (!dl.ok) {
                            msgs.append("❌ " + (dl.error ?: "téléchargement en échec"))
                        } else {
                            msgs.append("⬇️ ${dl.downloaded} téléchargé(s) · ")
                                .append("${dl.skipped} déjà présent(s) · ")
                                .append("${dl.errors.size} erreur(s)")
                            dl.errors.take(5).forEach { e -> msgs.append("\n⚠️ $e") }
                            msgs.append("\n📦 ${im.imported} importée(s) · ")
                                .append("${im.duplicate} déjà en base")
                            im.errors.take(5).forEach { e -> msgs.append("\n⚠️ $e") }
                            if (dl.errors.isNotEmpty()) {
                                msgs.append(
                                    "\nℹ️ Relancez pour récupérer les erreurs " +
                                        "(limite API : 100 req/min)")
                            }
                            repo.refresh()
                        }
                        messages = msgs.toString().split("\n")
                    } catch (e: Exception) {
                        messages = listOf("❌ ${e.message}")
                    } finally {
                        busy = false
                        dlProgressFlow.update { 0f to "" }
                        imProgressFlow.update { 0f to "" }
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("⬇️ Télécharger + importer")
        }
        if (busy) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("1️⃣ Téléchargement Garmin (API)", style = MaterialTheme.typography.labelLarge)
                LinearProgressIndicator(
                    progress = { dlFrac },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (dlLabel.isNotEmpty()) {
                    Text(dlLabel, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                Text("2️⃣ Enregistrement en base de données", style = MaterialTheme.typography.labelLarge)
                LinearProgressIndicator(
                    progress = { imFrac },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (imLabel.isNotEmpty()) {
                    Text(imLabel, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        messages.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }

        HorizontalDivider()
        Text("🧮 Stats précalculées", style = MaterialTheme.typography.titleMedium)
        Text(
            "Les pages Performance lisent des tables précalculées : à recliquer " +
                "après chaque import (peut prendre plusieurs minutes).",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(
            onClick = {
                if (statsBusy || apiKey.isBlank()) return@OutlinedButton
                statsBusy = true
                statsMsg = null
                scope.launch {
                    try {
                        val r = Models.stats(repo.calcStats { l ->
                            dlProgressFlow.update { 0f to l }
                        })
                        statsMsg = if (r.ok) {
                            "✅ Stats : " + r.summary.entries.joinToString(" · ") {
                                "${it.key} ${it.value}"
                            }
                        } else "❌ ${r.error ?: "échec"}"
                        if (r.ok) repo.refresh()
                    } catch (e: Exception) {
                        statsMsg = "❌ ${e.message}"
                    } finally {
                        statsBusy = false
                        dlProgressFlow.update { 0f to "" }
                    }
                }
            },
            enabled = !statsBusy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("🧮 Calculer les stats")
        }
        if (statsBusy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (dlLabel.isNotEmpty()) {
                Text(dlLabel, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        statsMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

        val info = statsInfo
        if (info != null) {
            Text(
                "Dernier calcul : " +
                    (info.lastCalcAt?.let { d ->
                        try {
                            java.time.LocalDateTime.parse(d,
                                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                                .format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
                        } catch (e: Exception) { d }
                    } ?: "jamais"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (info.nbAtCalc != null && info.activities != info.nbAtCalc) {
                Text(
                    "⚠️ Stats calculées sur ${info.nbAtCalc} activités, la base en " +
                        "contient ${info.activities} : cliquez sur « Calculer les stats ».",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        if (IS_TEST_MODE) {
            HorizontalDivider()
            Text("🧪 Mode Test", style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary)
            OutlinedButton(
                onClick = {
                    if (busy || statsBusy) return@OutlinedButton
                    scope.launch {
                        try {
                            repo.clearDb()
                            messages = listOf("🗑️ Base de données entièrement vidée.")
                            statsMsg = null
                            repo.refresh()
                        } catch (e: Exception) {
                            messages = listOf("❌ Erreur de vidage : ${e.message}")
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                )
            ) {
                Text("🗑️ Vider la base de données")
            }
        }
    }
}
