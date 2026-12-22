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
import fr.statsport.app.core.CapData
import fr.statsport.app.core.Models
import fr.statsport.app.core.Repository
import java.util.Locale

private val CAP_CATS = listOf("3 km", "5 km", "10 km", "15 km", "Semi", "Marathon")
private val VMA_RULES = mapOf("3 km" to 0.98, "5 km" to 0.95, "10 km" to 0.90,
    "15 km" to 0.88, "Semi" to 0.85, "Marathon" to 0.80)
private val CAT_COLORS = listOf(
    Color(0xFF1E88E5), Color(0xFF43A047), Color(0xFFFB8C00),
    Color(0xFF8E24AA), Color(0xFF00ACC1), Color(0xFFE53935),
)

@Composable
fun CapScreen(repo: Repository) {
    val version by repo.version.collectAsState()
    var data by remember { mutableStateOf<CapData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(version) {
        try {
            data = Models.cap(repo.json("cap"))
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
        EmptyMsg("Aucune course à pied exploitable dans la base. " +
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
        Text("🏃 Performance CAP", style = MaterialTheme.typography.headlineSmall)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("Distance totale CAP", fmt1(d.totalKm) + " km", Modifier.fillMaxWidth())
        }

        if (d.distByYear.isNotEmpty()) {
            Text("Évolution de la distance par année", style = MaterialTheme.typography.titleMedium)
            SimpleBarChart(
                d.distByYear.map { BarItem(it.year.toString(), it.km.toFloat(), Color(0xFF43A047)) },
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
                    Column(Modifier.width(128.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        KpiCard("Record ${r.cat}", fmtPace(r.pace),
                            Modifier.fillMaxWidth())
                        Text(
                            fmtTime(r.time) + " · " + fmtDate(r.date),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Meilleures performances par année.
        if (d.table.isNotEmpty()) {
            Text("Records par année", style = MaterialTheme.typography.titleMedium)

            val allTimeBestPace = remember(d.table) {
                CAP_CATS.associateWith { cat ->
                    d.table.mapNotNull { it.cells[cat] }.minOrNull()
                }
            }

            val capCellBackgrounds = remember(d.table, allTimeBestPace) {
                d.table.map { t ->
                    listOf(null) + CAP_CATS.map { c ->
                        val p = t.cells[c]
                        val bestP = allTimeBestPace[c]
                        if (p != null && bestP != null && Math.abs(p - bestP) < 1e-4) {
                            Color(0xFF43A047).copy(alpha = 0.35f)
                        } else null
                    }
                }
            }

            DataGrid(
                headers = listOf("Année") + CAP_CATS,
                rows = d.table.map { t ->
                    listOf(t.year.toString()) + CAP_CATS.map { c ->
                        val p = t.cells[c]
                        val tm = t.times[c]
                        val dt = t.dates[c]
                        if (p == null || tm == null) "—"
                        else "${fmtTimeCap(tm)}\n${fmtPace(p)}\n${fmtShortDate(dt)}"
                    }
                },
                cellBackgrounds = capCellBackgrounds,
            )
            Text(
                "Format : Temps / Allure (/km) / Date (jj/mm/aa). Cases vertes : record absolu toute année confondue.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Exercices types à partir de la VMA de référence.
        d.vmaRef?.let { v ->
            Text(
                "Exercices types — VMA de référence : " +
                    String.format(Locale.FRANCE, "%.1f", v) + " km/h" +
                    (d.vmaSrc?.let { " ($it)" } ?: ""),
                style = MaterialTheme.typography.titleMedium,
            )
            DataGrid(
                listOf("% VMA", "Vitesse", "Allure", "Type"),
                d.exercises.map {
                    listOf(it.pct,
                        String.format(Locale.FRANCE, "%.1f", it.speed) + " km/h",
                        it.pace, it.type)
                },
            )
        }

        // Évolution.
        if (d.evolution.isNotEmpty()) {
            Text("Évolution (min/km)", style = MaterialTheme.typography.titleMedium)
            val years = d.evolution.map { it.year }.distinct().sorted()
            SimpleLineChart(
                series = CAP_CATS.mapIndexed { i, c ->
                    LineSeries(c, CAT_COLORS[i % CAT_COLORS.size],
                        d.evolution.filter { it.cat == c }
                            .map { years.indexOf(it.year).toFloat() to it.paceMin.toFloat() })
                },
                xLabels = years.map { it.toString() },
            )
        }

        // Détail des performances retenues.
        if (d.table.isNotEmpty()) {
            Text("Détail des performances retenues",
                style = MaterialTheme.typography.titleMedium)
            DataGrid(
                listOf("Année", "Dist.", "Allure", "Date"),
                d.table.flatMap { t ->
                    CAP_CATS.mapNotNull { c ->
                        t.cells[c]?.let { p ->
                            listOf(t.year.toString(), c, fmtPace(p), fmtShortDate(t.dates[c]))
                        }
                    }
                },
            )
        }
    }
}
