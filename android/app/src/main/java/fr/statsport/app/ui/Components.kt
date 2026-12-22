package fr.statsport.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

fun fmtTimeCap(s: Double?): String {
    if (s == null || s.isNaN() || s <= 0) return "—"
    val sec = Math.round(s)
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val ss = sec % 60
    return when {
        h > 0 -> "%dh%02dm".format(h, m)
        m > 0 -> "%dm%02ds".format(m, ss)
        else -> "%ds".format(ss)
    }
}

fun fmtPace(paceS: Double?): String {
    if (paceS == null || paceS.isNaN() || paceS <= 0) return "—"
    val totalSec = Math.round(paceS)
    val m = totalSec / 60
    val s = totalSec % 60
    return "%d:%02d/km".format(m, s)
}

private val DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val SHORT_DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yy")

fun fmtDate(iso: String?): String {
    if (iso.isNullOrBlank()) return "—"
    return try {
        Instant.parse(iso).atZone(ZoneOffset.UTC).format(DATE_FMT)
    } catch (e: Exception) {
        iso.take(10)
    }
}

fun fmtShortDate(iso: String?): String {
    if (iso.isNullOrBlank()) return "—"
    return try {
        Instant.parse(iso).atZone(ZoneOffset.UTC).format(SHORT_DATE_FMT)
    } catch (e: Exception) {
        if (iso.length >= 10) {
            val y = iso.substring(2, 4)
            val m = iso.substring(5, 7)
            val d = iso.substring(8, 10)
            "$d/$m/$y"
        } else iso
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
 * Tableau étiré sur toute la largeur de l'écran avec alignement vertical
 * parfait des cellules et des en-têtes de colonnes.
 */
@Composable
fun DataGrid(
    headers: List<String>,
    rows: List<List<String>>,
    modifier: Modifier = Modifier,
    cellBackgrounds: List<List<Color?>>? = null,
    onCellClick: ((rowIndex: Int, colIndex: Int) -> Unit)? = null,
) {
    if (headers.isEmpty()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface)
    ) {
        // En-têtes
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.primaryContainer),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            headers.forEachIndexed { colIdx, h ->
                Text(
                    text = h,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    textAlign = if (colIdx == 0) TextAlign.Start else TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
        // Lignes de contenu
        rows.forEachIndexed { rowIndex, r ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (rowIndex % 2 == 0) Color.Transparent
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                headers.indices.forEach { colIdx ->
                    val cellText = r.getOrNull(colIdx) ?: ""
                    val customBg = cellBackgrounds?.getOrNull(rowIndex)?.getOrNull(colIdx)
                    val isClickable = onCellClick != null && colIdx > 0 && cellText != "—" && cellText.isNotBlank()
                    val cellModifier = Modifier
                        .weight(1f)
                        .then(
                            if (customBg != null) Modifier.background(customBg, RoundedCornerShape(4.dp))
                            else Modifier
                        )
                        .then(
                            if (isClickable && onCellClick != null) Modifier.clickable { onCellClick(rowIndex, colIdx) }
                            else Modifier
                        )
                        .padding(horizontal = 3.dp, vertical = 5.dp)

                    Text(
                        text = cellText,
                        modifier = cellModifier,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            lineHeight = 13.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = if (colIdx == 0) TextAlign.Start else TextAlign.Center,
                        maxLines = 4,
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
