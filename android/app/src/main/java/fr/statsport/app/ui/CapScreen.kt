package fr.statsport.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.statsport.app.core.CapData
import fr.statsport.app.core.Models
import fr.statsport.app.core.Repository
import java.util.Locale

private val CAP_CATS = listOf("3 km", "5 km", "10 km", "15 km", "Semi", "Marathon")
private val CAP_DIST_KM = mapOf(
    "3 km" to 3.0,
    "5 km" to 5.0,
    "10 km" to 10.0,
    "15 km" to 15.0,
    "Semi" to 21.0975,
    "Marathon" to 42.195,
)
private val VMA_RULES = mapOf("3 km" to 0.98, "5 km" to 0.95, "10 km" to 0.90,
    "15 km" to 0.88, "Semi" to 0.85, "Marathon" to 0.80)
private val CAT_COLORS = listOf(
    Color(0xFF1E88E5), Color(0xFF43A047), Color(0xFFFB8C00),
    Color(0xFF8E24AA), Color(0xFF00ACC1), Color(0xFFE53935),
)

data class CapCellDetails(
    val dateIso: String?,
    val cat: String,
    val time: Double,
    val pace: Double,
    val vma: Double,
)

@Composable
fun CapScreen(repo: Repository) {
    val version by repo.version.collectAsState()
    var data by remember { mutableStateOf<CapData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var activeCellDetails by remember { mutableStateOf<CapCellDetails?>(null) }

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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("Distance totale CAP", fmt1(d.totalKm) + " km", Modifier.fillMaxWidth())
        }

        if (d.distByYear.isNotEmpty()) {
            Text("Distance annuelle", style = MaterialTheme.typography.titleMedium)
            SimpleBarChart(
                d.distByYear.map { BarItem(it.year.toString(), it.km.toFloat(), Color(0xFF43A047)) },
                format = { String.format(Locale.FRANCE, "%.0f", it) + " km" },
            )
        }

        // RP (2 lignes de 3 tuiles).
        if (d.records.isNotEmpty()) {
            Text("RP", style = MaterialTheme.typography.titleMedium)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                d.records.chunked(3).forEach { rowRecords ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowRecords.forEach { r ->
                            val distKm = CAP_DIST_KM[r.cat] ?: 1.0
                            val p = r.pace ?: (r.time?.let { it / distKm })
                            val tm = r.time ?: (p?.let { it * distKm })
                            val vma = if (p != null && p > 0) (3600.0 / p) / (VMA_RULES[r.cat] ?: 0.85) else 0.0

                            KpiCard(
                                label = r.cat,
                                value = if (tm != null && tm > 0) fmtTimeCap(tm) else "—",
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(enabled = tm != null && tm > 0) {
                                        activeCellDetails = CapCellDetails(
                                            dateIso = r.date,
                                            cat = r.cat,
                                            time = tm ?: 0.0,
                                            pace = p ?: 0.0,
                                            vma = vma
                                        )
                                    }
                            )
                        }
                        repeat(3 - rowRecords.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // RPA (Records par année).
        if (d.table.isNotEmpty()) {
            Text("RPA", style = MaterialTheme.typography.titleMedium)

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
                        val distKm = CAP_DIST_KM[c] ?: 1.0
                        val tm = t.times[c] ?: (p?.let { it * distKm })
                        if (tm == null || tm <= 0) "—" else fmtTimeCap(tm)
                    }
                },
                cellBackgrounds = capCellBackgrounds,
                onCellClick = { rowIndex, colIndex ->
                    if (rowIndex in d.table.indices && colIndex - 1 in CAP_CATS.indices) {
                        val t = d.table[rowIndex]
                        val cat = CAP_CATS[colIndex - 1]
                        val p = t.cells[cat]
                        val distKm = CAP_DIST_KM[cat] ?: 1.0
                        val tm = t.times[cat] ?: (p?.let { it * distKm })
                        val dt = t.dates[cat]
                        if (p != null && tm != null && p > 0) {
                            val vma = (3600.0 / p) / (VMA_RULES[cat] ?: 0.85)
                            activeCellDetails = CapCellDetails(dt, cat, tm, p, vma)
                        }
                    }
                }
            )
            Text(
                "Appuyez sur un temps pour voir le détail (Date, Allure, VMA). Cases vertes : record absolu.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Exercices types & VMA de référence.
        d.vmaRef?.let { v ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "VMA de référence :",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = String.format(Locale.FRANCE, "%.1f km/h", v),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFF43A047).copy(alpha = 0.35f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }

            Text("Exercices types", style = MaterialTheme.typography.titleMedium)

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
    }

    // Bulle/Bulle d'information au milieu de l'écran lors du clic sur une case
    activeCellDetails?.let { details ->
        AlertDialog(
            onDismissRequest = { activeCellDetails = null },
            confirmButton = {
                TextButton(onClick = { activeCellDetails = null }) {
                    Text("Fermer")
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = fmtDate(details.dateIso),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Text(
                        text = details.cat,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Text(
                        text = fmtTimeCap(details.time),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = fmtPace(details.pace),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Text(
                        text = "VMA ${String.format(Locale.FRANCE, "%.1f", details.vma)}km/h",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        )
    }
}
