package fr.statsport.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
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

data class VeloCellDetails(
    val dateIso: String?,
    val cat: String,
    val time: Double?,
    val speed: Double?,
    val valueStr: String?,
    val powerW: Double?,
)

@Composable
fun VeloScreen(repo: Repository) {
    val version by repo.version.collectAsState()
    var includeVirtual by remember { mutableStateOf(true) }
    var data by remember { mutableStateOf<VeloData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var activeVeloDetails by remember { mutableStateOf<VeloCellDetails?>(null) }

    LaunchedEffect(version) {
        try {
            data = Models.velo(repo.json("velo", true))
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

    val totalKmDisplay = if (includeVirtual) {
        if (d.distByYearStacked.isNotEmpty()) d.distByYearStacked.sumOf { it.totalKm } else d.totalKm
    } else {
        if (d.distByYearStacked.isNotEmpty()) d.distByYearStacked.sumOf { it.outdoorKm } else d.totalKm
    }

    val cardLabel = if (includeVirtual) "Distance totale vélo" else "Distance totale vélo (hors virtuel)"

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard(
                label = cardLabel,
                value = fmt1(totalKmDisplay) + " km",
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { includeVirtual = !includeVirtual }
            )
        }

        if (d.distByYearStacked.isNotEmpty() || d.distByYear.isNotEmpty()) {
            Text("Distance annuelle", style = MaterialTheme.typography.titleMedium)

            val chartStackedItems = d.distByYearStacked.map { item ->
                val vals = mutableMapOf<String, Float>()
                vals["Vélo"] = item.outdoorKm.toFloat()
                if (includeVirtual) {
                    vals["Vélo virtuel"] = item.virtualKm.toFloat()
                }
                StackedBarItem(item.year.toString(), vals)
            }

            val chartColors = mapOf(
                "Vélo" to Color(0xFFFB8C00), // Orange
                "Vélo virtuel" to Color(0xFFE53935), // Rouge
            )

            StackedBarChart(
                items = chartStackedItems,
                enabledCategories = if (includeVirtual) setOf("Vélo", "Vélo virtuel") else setOf("Vélo"),
                colors = chartColors,
            )
        }

        // RP (2 lignes de 3 tuiles : 40km, 60km, 80km / 100km, max dist, Max D+).
        if (d.records.isNotEmpty() || d.longestKm != null || d.maxd != null) {
            Text("RP", style = MaterialTheme.typography.titleMedium)

            val r40 = d.records.find { it.cat == "40 km" }
            val r60 = d.records.find { it.cat == "60 km" }
            val r80 = d.records.find { it.cat == "80 km" }
            val r100 = d.records.find { it.cat == "100 km" }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Ligne 1 : 40 km / 60 km / 80 km
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KpiCard(
                        label = "40 km",
                        value = if (r40?.time != null) fmtTimeCap(r40.time) else "—",
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = r40 != null) {
                                activeVeloDetails = VeloCellDetails(
                                    dateIso = r40?.date,
                                    cat = "40km",
                                    time = r40?.time,
                                    speed = r40?.speed,
                                    valueStr = null,
                                    powerW = r40?.powerW,
                                )
                            }
                    )
                    KpiCard(
                        label = "60 km",
                        value = if (r60?.time != null) fmtTimeCap(r60.time) else "—",
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = r60 != null) {
                                activeVeloDetails = VeloCellDetails(
                                    dateIso = r60?.date,
                                    cat = "60km",
                                    time = r60?.time,
                                    speed = r60?.speed,
                                    valueStr = null,
                                    powerW = r60?.powerW,
                                )
                            }
                    )
                    KpiCard(
                        label = "80 km",
                        value = if (r80?.time != null) fmtTimeCap(r80.time) else "—",
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = r80 != null) {
                                activeVeloDetails = VeloCellDetails(
                                    dateIso = r80?.date,
                                    cat = "80km",
                                    time = r80?.time,
                                    speed = r80?.speed,
                                    valueStr = null,
                                    powerW = r80?.powerW,
                                )
                            }
                    )
                }

                // Ligne 2 : 100 km / max dist / Max D+
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KpiCard(
                        label = "100 km",
                        value = if (r100?.time != null) fmtTimeCap(r100.time) else "—",
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = r100 != null) {
                                activeVeloDetails = VeloCellDetails(
                                    dateIso = r100?.date,
                                    cat = "100km",
                                    time = r100?.time,
                                    speed = r100?.speed,
                                    valueStr = null,
                                    powerW = r100?.powerW,
                                )
                            }
                    )
                    KpiCard(
                        label = "max dist",
                        value = if (d.longestKm != null) "${Math.round(d.longestKm)}km" else "—",
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = d.longestKm != null) {
                                activeVeloDetails = VeloCellDetails(
                                    dateIso = d.longestDate,
                                    cat = "max dist",
                                    time = null,
                                    speed = null,
                                    valueStr = if (d.longestKm != null) "${Math.round(d.longestKm)}km" else null,
                                    powerW = null,
                                )
                            }
                    )
                    KpiCard(
                        label = "Max D+",
                        value = if (d.maxd != null) "${Math.round(d.maxd)}m" else "—",
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = d.maxd != null) {
                                activeVeloDetails = VeloCellDetails(
                                    dateIso = d.maxdDate,
                                    cat = "Max D+",
                                    time = null,
                                    speed = null,
                                    valueStr = if (d.maxd != null) "${Math.round(d.maxd)}m" else null,
                                    powerW = null,
                                )
                            }
                    )
                }
            }
        }

        // RPA (Records par année).
        if (d.table.isNotEmpty()) {
            Text("RPA", style = MaterialTheme.typography.titleMedium)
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

    // Bulle d'information au milieu de l'écran lors du clic sur une tuile
    activeVeloDetails?.let { details ->
        AlertDialog(
            onDismissRequest = { activeVeloDetails = null },
            confirmButton = {
                TextButton(onClick = { activeVeloDetails = null }) {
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

                    if (details.time != null && details.time > 0) {
                        Text(
                            text = fmtTimeCap(details.time),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold
                        )
                    } else if (!details.valueStr.isNullOrBlank()) {
                        Text(
                            text = details.valueStr,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (details.speed != null && details.speed > 0) {
                        Text(
                            text = String.format(Locale.FRANCE, "%.1fkm/h", details.speed),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    val powerTxt = if (details.powerW != null && details.powerW > 0) {
                        "${Math.round(details.powerW)}w"
                    } else {
                        "non mesuré"
                    }

                    Text(
                        text = powerTxt,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        )
    }
}
