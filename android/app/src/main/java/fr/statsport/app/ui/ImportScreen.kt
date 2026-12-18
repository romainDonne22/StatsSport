package fr.statsport.app.ui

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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.statsport.app.core.Models
import fr.statsport.app.core.Repository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter

/**
 * Onglet ⚙️ Import : un seul bouton « Télécharger + importer » (l'import en
 * base se lance automatiquement à la fin du téléchargement), puis le bouton
 * « Calculer les stats ». Les données restent dans le dossier privé de l'app.
 */
@Composable
fun ImportScreen(repo: Repository) {
    val context = LocalContext.current
    // Garde l'écran allumé pendant les opérations longues (téléchargements,
    // calcul des stats) : Android suspendrait sinon l'app au bout de quelques s.
    DisposableEffect(Unit) {
        val flags = context.window.attributes.flags or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        context.window.attributes = context.window.attributes.apply { this.flags = flags }
        onDispose {
            context.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val settings by produceState<Triple<String, String, String>?>(initial = null) {
        value = repo.readSettings()
    }
    var apiKey by rememberSaveable { mutableStateOf("") }
    var start by rememberSaveable { mutableStateOf("") }
    var end by rememberSaveable { mutableStateOf("") }
    var inited by rememberSaveable { mutableStateOf(false) }
    if (settings != null && !inited) {
        apiKey = settings!!.first
        start = settings!!.second
        end = settings!!.third
        inited = true
    }

    var force by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var statsBusy by remember { mutableStateOf(false) }
    val progress = remember { MutableStateFlow(0f to "") }
    val (frac, label) by progress.collectAsState()
    var messages by remember { mutableStateOf<List<String>>(emptyList()) }
    var statsMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val statsInfo by produceState<fr.statsport.app.core.StatsInfo?>(initial = null) {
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
                            onProgress = { f, l -> progress.update { f to l } })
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
                        progress.update { 0f to "" }
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("⬇️ Télécharger + importer")
        }
        if (busy) {
            LinearProgressIndicator(
                progress = { frac },
                modifier = Modifier.fillMaxWidth(),
            )
            if (label.isNotEmpty()) {
                Text(label, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                            progress.update { 0f to l }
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
                        progress.update { 0f to "" }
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
            if (label.isNotEmpty()) {
                Text(label, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        statsMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

        statsInfo?.let { holder ->
            val info = holder.info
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
    }
}
