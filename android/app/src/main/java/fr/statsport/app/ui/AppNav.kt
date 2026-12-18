package fr.statsport.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.statsport.app.core.Repository

private val PAGES = listOf(
    "⚙️ Import", "📊 Tableau de bord", "🔥 Triathlon",
    "🏃 CAP", "🚴 Vélo", "🏊 Natation", "❤️ Zones FC",
)

/** Écran principal : onglets horizontaux + contenu de la page sélectionnée. */
@Composable
fun AppNav() {
    val repo = remember { Repository(LocalContext.current) }
    var page by rememberSaveable { mutableIntStateOf(1) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PAGES.forEachIndexed { i, title ->
                Surface(
                    onClick = { page = i },
                    shape = RoundedCornerShape(14.dp),
                    color = if (i == page) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (i == page) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(0.dp))
        }
        when (page) {
            0 -> ImportScreen(repo)
            1 -> DashboardScreen(repo)
            2 -> TriathlonScreen(repo)
            3 -> CapScreen(repo)
            4 -> VeloScreen(repo)
            5 -> SwimScreen(repo)
            6 -> HrZonesScreen(repo)
        }
    }
}
