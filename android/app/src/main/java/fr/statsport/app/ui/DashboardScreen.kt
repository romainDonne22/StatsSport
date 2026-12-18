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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.statsport.app.core.Models
import fr.statsport.app.core.Repository
import fr.statsport.app.core.DashData
import fr.statsport.app.core.PointRow

@Composable
fun DashboardScreen(repo: Repository) {
    val version by repo.version.collectAsState()
    val key by repo.currentKey.collectAsState()

    var data by remember { mutableStateOf<DashData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(version, key) {
        if (key.isEmpty()) return@LaunchedEffect
        try {
            data = Models.dash(repo.json("dashboard"))
        } catch (e: Exception) {
            error = e.message
        }
    }

    // Détail d'une activité (FC / puissance).
    var selId by remember { mutableLongStateOf(-1L) }
    var selLabel by remember { mutableStateOf<String?>(null) }
    var points by remember { mutableStateOf<List<PointRow>?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(selId, key) {
        if (selId >= 0) {
            try {
                points = Models.points(repo.json("activity_points", selId))
            } catch (e: Exception) {
                points = emptyList()
            }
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
    if (data.count == 0) {
        EmptyMsg("Aucune activité. Commencez par l'onglet ⚙️ Import.")
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("Activités", String.format("%,d", data.count), Modifier.weight(1f))
            KpiCard("Distance", fmt1(data.km) + " km", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("Temps", fmt1(data.hours) + " h", Modifier.weight(1f))
            KpiCard("D+ total", fmtInt(data.elev) + " m", Modifier.weight(1f))
        }

        Text("Volume dans le temps (km/mois)",
            style = MaterialTheme.typography.titleMedium)
        SimpleBarChart(
            data.monthly.map {
                BarItem(it.month.takeLast(5), it.km.toFloat(), Color(0xFF1E88E5))
            },
            format = { String.format("%.0f", it) + " km" },
        )

        Text("Activités (500 dernières)",
            style = MaterialTheme.typography.titleMedium)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            DataGrid(
                listOf("Date", "Sport", "km", "Dur", "D+ (m)", "FC", "Pui."),
                data.activities.map { a ->
                    listOf(
                        fmtDate(a.date), a.sport, fmt1(a.km), fmt1(a.dur),
                        fmtInt(a.elev), fmtInt(a.hr), fmtInt(a.power),
                    )
                },
            )
        }

        Text("Détail d'une activité", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(
            onClick = { menuOpen = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(selLabel ?: "Choisir une activité…", maxLines = 1)
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            data.activities.take(100).forEach { a ->
                DropdownMenuItem(
                    text = {
                        Text(
                            "${fmtDate(a.date)} · ${a.sport} · " +
                                (if (a.km != null) fmt1(a.km) + " km" else "sans distance"),
                            maxLines = 1,
                        )
                    },
                    onClick = {
                        selId = a.id
                        selLabel = "${fmtDate(a.date)} · ${a.sport}"
                        menuOpen = false
                    },
                )
            }
        }
        points?.let { pts ->
            if (pts.isEmpty()) {
                Text("Pas de série temporelle pour cette activité.",
                    style = MaterialTheme.typography.bodySmall)
            } else {
                val t0 = pts.firstNotNullOfOrNull { it.t } ?: 0.0
                val hr = pts.filter { it.hr != null && it.t != null }
                    .map { (it.t!! - t0).toFloat() to it.hr!!.toFloat() }
                val pw = pts.filter { it.power != null && it.t != null }
                    .map { (it.t!! - t0).toFloat() to it.power!!.toFloat() }
                if (hr.isNotEmpty()) {
                    Text("Fréquence cardiaque (bpm)",
                        style = MaterialTheme.typography.labelLarge)
                    SimpleLineChart(
                        listOf(LineSeries("FC", Color(0xFFEF5350), hr)),
                        yFormat = { String.format("%.0f", it) },
                        height = 180.dp,
                    )
                }
                if (pw.isNotEmpty()) {
                    Text("Puissance (W)", style = MaterialTheme.typography.labelLarge)
                    SimpleLineChart(
                        listOf(LineSeries("Puissance", Color(0xFF42A5F5), pw)),
                        yFormat = { String.format("%.0f", it) },
                        height = 180.dp,
                    )
                }
            }
        }
    }
}
