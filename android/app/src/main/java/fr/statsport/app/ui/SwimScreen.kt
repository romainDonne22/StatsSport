package fr.statsport.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.statsport.app.core.Models
import fr.statsport.app.core.Repository
import fr.statsport.app.core.SwimData
import java.util.Locale

private val SWIM_CATS = listOf("400 m", "1 000 m", "1 500 m", "2 000 m")

@Composable
fun SwimScreen(repo: Repository) {
    val version by repo.version.collectAsState()
    var data by remember { mutableStateOf<SwimData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(version) {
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
    val d = data
    if (d == null) {
        LoadingBox()
        return
    }
    if (d.records.isEmpty() && d.distByYear.isEmpty()) {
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

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("Distance totale Natation", fmt1(d.totalKm) + " km", Modifier.fillMaxWidth())
        }

        if (d.distByYear.isNotEmpty()) {
            Text("Évolution de la distance par année", style = MaterialTheme.typography.titleMedium)
            SimpleBarChart(
                d.distByYear.map { BarItem(it.year.toString(), it.km.toFloat(), Color(0xFF0288D1)) },
                format = { String.format(Locale.FRANCE, "%.0f", it) + " km" },
            )
        }

        // Records tous temps.
        if (d.records.isNotEmpty()) {
            Text("Records tous temps", style = MaterialTheme.typography.titleMedium)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                d.records.forEach { r ->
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
        }

        // Temps du record par année.
        if (d.table.isNotEmpty()) {
            Text("Record par année", style = MaterialTheme.typography.titleMedium)
            DataGrid(
                listOf("Année") + SWIM_CATS,
                d.table.map { t ->
                    listOf(t.year.toString()) + SWIM_CATS.map { c -> fmtTime(t.cells[c]) }
                },
            )
        }

        // Détail.
        if (d.detail.isNotEmpty()) {
            Text("Détail des meilleures performances",
                style = MaterialTheme.typography.titleMedium)
            DataGrid(
                listOf("Année", "Dist.", "Temps", "min/100 m", "Date", "Sortie (m)"),
                d.detail.map { item ->
                    val pace = item.time?.let { t -> t / (item.m ?: 0.0) * 100.0 }
                    listOf(item.year.toString(), item.cat, fmtTime(item.time),
                        fmtPace(pace), fmtDate(item.date), fmtInt(item.m))
                },
            )
        }
    }
}
