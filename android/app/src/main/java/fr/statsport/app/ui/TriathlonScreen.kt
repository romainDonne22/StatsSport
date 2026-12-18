package fr.statsport.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import fr.statsport.app.core.TriData

@Composable
fun TriathlonScreen(repo: Repository) {
    val version by repo.version.collectAsState()
    val key by repo.currentKey.collectAsState()
    var data by remember { mutableStateOf<TriData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(version, key) {
        if (key.isEmpty()) return@LaunchedEffect
        try {
            data = Models.tri(repo.json("triathlon"))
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
    if (data.byYear.isEmpty()) {
        EmptyMsg("Aucune activité natation / vélo / course à pied dans la base.")
        return
    }

    val years = data.byYear.map { it.year }.distinct().sorted()
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("🏊‍♂️ 🚴 🏃 Triathlon", style = MaterialTheme.typography.headlineSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("🏊 Natation", fmt1(data.totals["swimming"]) + " km",
                Modifier.weight(1f))
            KpiCard("🚴 Vélo", fmt1(data.totals["cycling"]) + " km",
                Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("🏃 Course", fmt1(data.totals["running"]) + " km",
                Modifier.weight(1f))
        }

        Text("Distance par discipline et par année (km)",
            style = MaterialTheme.typography.titleMedium)
        SimpleLineChart(
            series = listOf(
                LineSeries("Natation", Color(0xFF0288D1),
                    data.byYear.map { years.indexOf(it.year).toFloat() to it.swim.toFloat() }),
                LineSeries("Vélo", Color(0xFFFB8C00),
                    data.byYear.map { years.indexOf(it.year).toFloat() to it.cycle.toFloat() }),
                LineSeries("Course", Color(0xFF43A047),
                    data.byYear.map { years.indexOf(it.year).toFloat() to it.run.toFloat() }),
            ),
            xLabels = years.map { it.toString() },
        )

        DataGrid(
            listOf("Année", "Natation", "Vélo", "Course"),
            data.byYear.map {
                listOf(it.year.toString(), fmt1(it.swim), fmt1(it.cycle), fmt1(it.run))
            },
        )
    }
}
