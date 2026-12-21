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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.statsport.app.core.Models
import fr.statsport.app.core.Repository
import fr.statsport.app.core.VeloData
import java.util.Locale

private val VELO_CATS = listOf("40 km", "60 km", "80 km", "100 km")
private val DUR_POWER = listOf(1, 2, 5, 10, 30, 60, 120, 300, 600, 1200, 3600, 7200)
private val DUR_LABELS = listOf("1 s", "2 s", "5 s", "10 s", "30 s", "1 min",
    "2 min", "5 min", "10 min", "20 min", "1 h", "2 h")
private val GROUP_COLORS = listOf(
    Color(0xFF1E88E5), Color(0xFFE53935), Color(0xFF43A047),
    Color(0xFFFB8C00), Color(0xFF8E24AA), Color(0xFF00ACC1),
)

@Composable
fun VeloScreen(repo: Repository) {
    val version by repo.version.collectAsState()
    var includeVirtual by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf<VeloData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(version, includeVirtual) {
        try {
            data = Models.velo(repo.json("velo", includeVirtual))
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
    if (d.records.isEmpty() && d.table.isEmpty() && d.distByYear.isEmpty()) {
        EmptyMsg("Aucune activité vélo dans la base. " +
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
        Text("🚴 Performance Vélo", style = MaterialTheme.typography.headlineSmall)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = includeVirtual, onCheckedChange = { includeVirtual = it })
            Text("Inclure le vélo virtuel", style = MaterialTheme.typography.bodyMedium)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("Distance totale Vélo", fmt1(d.totalKm) + " km", Modifier.fillMaxWidth())
        }

        if (d.distByYear.isNotEmpty()) {
            Text("Évolution de la distance par année", style = MaterialTheme.typography.titleMedium)
            SimpleBarChart(
                d.distByYear.map { BarItem(it.year.toString(), it.km.toFloat(), Color(0xFFFB8C00)) },
                format = { String.format(Locale.FRANCE, "%.0f", it) + " km" },
            )
        }

        // Records tous temps + plus longue sortie + max D+.
        if (d.records.isNotEmpty() || d.longestKm != null || d.maxd != null) {
            Text("Records et performances", style = MaterialTheme.typography.titleMedium)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                d.records.forEach { r ->
                    Column(Modifier.width(120.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        KpiCard("Record ${r.cat}", fmtTime(r.time), Modifier.fillMaxWidth())
                        Text(
                            (r.speed?.let { String.format(Locale.FRANCE, "%.1f", it) + " km/h" } ?: "") +
                                " · " + fmtDate(r.date),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (d.longestKm != null) {
                    Column(Modifier.width(120.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        KpiCard("Plus longue", fmt1(d.longestKm) + " km", Modifier.fillMaxWidth())
                        Text(fmtDate(d.longestDate),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (d.maxd != null) {
                    Column(Modifier.width(120.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        KpiCard("Max D+", fmtInt(d.maxd) + " m", Modifier.fillMaxWidth())
                        Text(fmtDate(d.maxdDate),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // Tableau année × record.
        if (d.table.isNotEmpty()) {
            Text("Records par année", style = MaterialTheme.typography.titleMedium)
            DataGrid(
                listOf("Année") + VELO_CATS + listOf("Plus longue (km)", "Max D+ (m)"),
                d.table.map { t ->
                    listOf(t.year.toString()) +
                        VELO_CATS.map { c -> fmtTime(t.cells[c]) } +
                        listOf(fmt1(t.longestKm), fmtInt(t.maxd))
                },
            )
        }

        // Puissance.
        if (d.curve.isNotEmpty()) {
            Text("⚡ Puissance — meilleure W/kg par durée",
                style = MaterialTheme.typography.titleMedium)
            val groups = d.curve.map { it.group }.distinct()
            SimpleLineChart(
                series = groups.mapIndexed { i, g ->
                    LineSeries(g, GROUP_COLORS[i % GROUP_COLORS.size],
                        d.curve.filter { it.group == g }
                            .map { DUR_POWER.indexOf(it.d).toFloat() to it.wkg.toFloat() })
                },
                xLabels = DUR_LABELS,
                yFormat = { String.format(Locale.FRANCE, "%.1f", it) },
            )
            val weightsTxt = d.weights.entries.joinToString(", ") { (g, r) ->
                "$g : ${r[0].toInt()}-${r[1].toInt()} kg"
            }
            Text(
                "Meilleure puissance moyenne (W/kg) en temps de mouvement, par année et par " +
                    "type. Poids : $weightsTxt" +
                    (d.pwSince?.let { ". Puissance disponible depuis $it." } ?: "") +
                    (if (d.excluded.isNotEmpty())
                        ". Exclues : " + d.excluded.joinToString(", ") else ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
