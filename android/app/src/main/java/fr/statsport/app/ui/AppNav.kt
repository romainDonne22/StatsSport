package fr.statsport.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.statsport.app.core.Repository

/** Écran principal : Bandeau supérieur SPORTDATA, sous-barre Perf et barre de navigation inférieure. */
@Composable
fun AppNav() {
    val context = LocalContext.current
    val repo = remember(context) { Repository(context) }

    var mainPage by rememberSaveable { mutableIntStateOf(1) } // 0: Import, 1: TdB, 2: Perf, 3: ZFC
    var perfSubPage by rememberSaveable { mutableIntStateOf(0) } // 0: CAP, 1: Vélo, 2: Natation

    Column(Modifier.fillMaxSize()) {
        // 1. Bandeau supérieur (Header avec logo SPORTDATA et bouton d'import)
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "SPORTDATA",
                    style = TextStyle(
                        fontStyle = FontStyle.Italic,
                        fontWeight = FontWeight.Black,
                        fontSize = 24.sp,
                        letterSpacing = 2.sp,
                        color = Color.Black
                    ),
                    modifier = Modifier.clickable { mainPage = 1 }
                )
                IconButton(
                    onClick = { mainPage = 0 }
                ) {
                    Text("⚙️", fontSize = 20.sp)
                }
            }
        }

        // 2. Second bandeau supérieur pour Perf (CAP / Vélo / Natation)
        if (mainPage == 2) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val perfTabs = listOf(
                        0 to "🏃 CAP",
                        1 to "🚴 Vélo",
                        2 to "🏊 NAT",
                    )
                    perfTabs.forEach { (subIndex, subTitle) ->
                        Surface(
                            onClick = { perfSubPage = subIndex },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = if (subIndex == perfSubPage) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                text = subTitle,
                                modifier = Modifier.padding(vertical = 8.dp),
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (subIndex == perfSubPage) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // 3. Zone de contenu principal
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when (mainPage) {
                0 -> ImportScreen(repo)
                1 -> DashboardScreen(repo)
                2 -> when (perfSubPage) {
                    0 -> CapScreen(repo)
                    1 -> VeloScreen(repo)
                    2 -> SwimScreen(repo)
                    else -> CapScreen(repo)
                }
                3 -> HrZonesScreen(repo)
            }
        }

        // 4. Barre de navigation inférieure (TdB, Perf, ZFC alignés sur toute la largeur)
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val bottomTabs = listOf(
                    1 to "📊 TdB",
                    2 to "⚡ Perf",
                    3 to "❤️ ZFC",
                )
                bottomTabs.forEach { (index, title) ->
                    Surface(
                        onClick = { mainPage = index },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        color = if (index == mainPage) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            text = title,
                            modifier = Modifier.padding(vertical = 12.dp),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (index == mainPage) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
