package fr.statsport.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---------------------------------------------------------------------------
// Formatage (mêmes conventions que l'app Streamlit)
// ---------------------------------------------------------------------------

fun fmtTime(s: Double?): String {
    if (s == null || s.isNaN()) return "—"
    val sec = s.toLong()
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val ss = sec % 60
    return when {
        h > 0 -> "$h h $m min"
        m > 0 -> "$m min $ss s"
        else -> "$ss s"
    }
}

fun fmtPace(paceS: Double?): String {
    if (paceS == null || paceS.isNaN()) return "—"
    val m = paceS / 60
    val s = paceS - m * 60
    return "%d:%02d".format(m.toLong(), s.toLong())
}

private val DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy")

fun fmtDate(iso: String?): String {
    if (iso.isNullOrBlank()) return "—"
    return try {
        Instant.parse(iso).atZone(ZoneOffset.UTC).format(DATE_FMT)
    } catch (e: Exception) {
        iso.take(10)
    }
}

/** "2026-03-30" -> "30/03/2026" (dates seules, stats_hr_zones). */
fun fmtDay(iso: String?): String {
    if (iso.isNullOrBlank() || iso.length < 10) return iso ?: "—"
    return "${iso.substring(8, 10)}/${iso.substring(5, 7)}/${iso.substring(0, 4)}"
}

fun fmt1(v: Double?): String =
    if (v == null || v.isNaN()) "—" else String.format(Locale.FRANCE, "%.1f", v)

fun fmtInt(v: Double?): String =
    if (v == null || v.isNaN()) "—" else String.format(Locale.FRANCE, "%d", v.toLong())

// ---------------------------------------------------------------------------
// Composants génériques
// ---------------------------------------------------------------------------

@Composable
fun KpiCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(text = value, style = MaterialTheme.typography.titleLarge, maxLines = 1)
        }
    }
}

/**
 * Tableau simple (en-tête + lignes), cellules tronquées sur une ligne.
 * À envelopper dans horizontalScroll() si trop de colonnes pour l'écran.
 */
@Composable
fun DataGrid(headers: List<String>, rows: List<List<String>>, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
            headers.forEach { h ->
                Text(
                    text = h,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
        rows.forEachIndexed { i, r ->
            Row(
                Modifier.background(
                    if (i % 2 == 0) Color.Transparent
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                )
            ) {
                r.forEach { c ->
                    Text(
                        text = c,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun LoadingBox() {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.CircularProgressIndicator()
    }
}

@Composable
fun EmptyMsg(msg: String) {
    Text(
        text = msg,
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        style = MaterialTheme.typography.bodyLarge,
    )
}
