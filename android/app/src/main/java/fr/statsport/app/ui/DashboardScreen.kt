package fr.statsport.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.statsport.app.core.DashData
import fr.statsport.app.core.Models
import fr.statsport.app.core.PointRow
import fr.statsport.app.core.Repository
import java.util.Locale

private val SPORT_COLORS = mapOf(
    "Vélo" to Color(0xFFFB8C00),       // Orange
    "Course à pied" to Color(0xFF43A047), // Vert
    "Natation" to Color(0xFF0288D1),    // Bleu
    "Randonnée" to Color(0xFF8E24AA),   // Violet
    "Musculation" to Color(0xFFE53935),  // Rouge
    "Marche" to Color(0xFF00ACC1),      // Cyan
    "Ski alpin" to Color(0xFF3949AB),   // Indigo
    "Aviron" to Color(0xFFD81B60),      // Rose
)

@Composable
fun DashboardScreen(repo: Repository) {
    val version by repo.version.collectAsState()
    val key by repo.currentKey.collectAsState()

    var data by remember { mutableStateOf<DashData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(version) {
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
    val d = data
    if (d == null) {
        LoadingBox()
        return
    }
    if (d.count == 0) {
        EmptyMsg("Aucune activité. Commencez par l'onglet ⚙️ Import.")
        return
    }

    val allSports = remember(d) {
        d.monthly.flatMap { it.bySport.keys }.distinct().sorted()
    }
    var enabledSports by remember(allSports) { mutableStateOf(allSports.toSet()) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("Activités", String.format(Locale.FRANCE, "%,d", d.count), Modifier.weight(1f))
            KpiCard("Distance", fmt1(d.km) + " km", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("Temps", fmt1(d.hours) + " h", Modifier.weight(1f))
            KpiCard("D+ total", fmtInt(d.elev) + " m", Modifier.weight(1f))
        }

        Text("Volume dans le temps (km/mois)", style = MaterialTheme.typography.titleMedium)

        if (allSports.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                allSports.forEach { sport ->
                    val isSelected = sport in enabledSports
                    val sportColor = SPORT_COLORS[sport] ?: Color(0xFF757575)
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            enabledSports = if (isSelected) {
                                enabledSports - sport
                            } else {
                                enabledSports + sport
                            }
                        },
                        label = { Text(sport, style = MaterialTheme.typography.labelMedium) },
                        leadingIcon = {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(sportColor)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = sportColor.copy(alpha = 0.2f),
                            selectedLabelColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    )
                }
            }
        }

        StackedBarChart(
            items = d.monthly.map { m ->
                val parts = m.month.split("-")
                val label = if (parts.size == 2) "${parts[1]}/${parts[0].takeLast(2)}" else m.month
                StackedBarItem(
                    label = label,
                    values = m.bySport.mapValues { it.value.toFloat() },
                )
            },
            enabledCategories = enabledSports,
            colors = SPORT_COLORS,
            format = { String.format(Locale.FRANCE, "%.0f", it) + " km" },
        )

        Text("Détail d'une activité", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(
            onClick = { menuOpen = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(selLabel ?: "Choisir une activité…", maxLines = 1)
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            d.activities.take(100).forEach { a ->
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
                        yFormat = { String.format(Locale.FRANCE, "%.0f", it) },
                        height = 180.dp,
                    )
                }
                if (pw.isNotEmpty()) {
                    Text("Puissance (W)", style = MaterialTheme.typography.labelLarge)
                    SimpleLineChart(
                        listOf(LineSeries("Puissance", Color(0xFF42A5F5), pw)),
                        yFormat = { String.format(Locale.FRANCE, "%.0f", it) },
                        height = 180.dp,
                    )
                }
            }
        }
    }
}
