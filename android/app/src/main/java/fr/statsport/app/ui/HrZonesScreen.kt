package fr.statsport.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import fr.statsport.app.core.HrData
import fr.statsport.app.core.Models
import fr.statsport.app.core.Repository

private val ZONE_COLORS = listOf(
    Color(0xFF3B82F6), // Z1
    Color(0xFF22C55E), // Z2
    Color(0xFFEAB30F), // Z3
    Color(0xFFF97316), // Z4
    Color(0xFFEF4444), // Z5
)

@Composable
fun HrZonesScreen(repo: Repository) {
    val version by repo.version.collectAsState()
    val key by repo.currentKey.collectAsState()
    var data by remember { mutableStateOf<HrData?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(version, key) {
        if (key.isEmpty()) return@LaunchedEffect
        try {
            data = Models.hr(repo.json("hr_zones"))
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
    if (data.groups.isEmpty()) {
        EmptyMsg("Aucune activité avec FC dans les stats précalculées. " +
            "Cliquez sur « 🧮 Calculer les stats » (onglet ⚙️ Import).")
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text("❤️ Zones Cardiaques", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Basées sur les 30 dernières activités avec FC de chaque groupe " +
                "(méthode de Karvonen, zones sur la réserve FC).",
            style = MaterialTheme.typography.bodySmall,
        )
        data.groups.forEach { g ->
            Text(g.title, style = MaterialTheme.typography.titleLarge)
            ZoneBars(g.zones.map { HrZoneBar(it.name, it.lo, it.hi) }, ZONE_COLORS)
            Text(
                "Base : ${g.n} dernières activités avec FC " +
                    "(${fmtDay(g.from)} → ${fmtDay(g.to)}) · " +
                    "FC max ${g.hrMax.toInt()} bpm · FC min ${g.hrMin.toInt()} bpm",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
