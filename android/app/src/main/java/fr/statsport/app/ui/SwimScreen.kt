package fr.statsport.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.statsport.app.core.Models
import fr.statsport.app.core.Repository
import fr.statsport.app.core.SwimData

private val SWIM_CATS = listOf("400 m", "1 000 m", "1 500 m", "2 000 m")

@Composable
fun SwimScreen(repo: Repository) {
    val version by repo.version.collectAsState()
    val key by repo.currentKey.collectAsState()
    var data by remember { mutableStateOf<SwimData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(version, key) {
        if (key.isEmpty()) return@LaunchedEffect
        try {
            data = Models.swim(repo.json("swim"))
        } catch (e: Exception) {
            error = e.message
        }
    }

    if (error != null) {
        EmptyMsg("Erreur : $error")
        return
    }
    data ?: run {
        LoadingBox()
        return
    }
    if (data.records.isEmpty()) {
        EmptyMsg("Aucune natation piscine exploitable dans la base. " +
            "Commencez par l'onglet ⚙️ Import.")
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("🏊 Performance Natation", style = MaterialTheme.typography.headlineSmall)

        // Records tous temps.
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            data.records.forEach { r ->
                Column(Modifier.width(132.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    KpiCard("Record ${r.cat}", fmtTime(r.time), Modifier.fillMaxWidth())
                    Text(
                        fmtPace(r.pace) + " /100 m · " + fmtDate(r.date),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Temps du record par année.
        Text("Record par année", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            DataGrid(
                listOf("Année") + SWIM_CATS,
                data.table.map { t ->
                    listOf(t.year.toString()) + SWIM_CATS.map { c -> fmtTime(t.cells[c]) }
                },
            )
        }

        // Détail.
        Text("Détail des meilleures performances",
            style = MaterialTheme.typography.titleMedium)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            DataGrid(
                listOf("Année", "Dist.", "Temps", "min/100 m", "Date", "Sortie (m)"),
                data.detail.map { d ->
                    val pace = d.time?.let { t -> t / (d.m ?: 0.0) * 100.0 }
                    listOf(d.year.toString(), d.cat, fmtTime(d.time),
                        fmtPace(pace), fmtDate(d.date), fmtInt(d.m))
                },
            )
        }
    }
}
