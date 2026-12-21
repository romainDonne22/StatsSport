package fr.statsport.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.ceil

// ---------------------------------------------------------------------------
// Barres empilées par discipline (6 mois visibles, scrollable)
// ---------------------------------------------------------------------------

data class StackedBarItem(
    val label: String,
    val values: Map<String, Float>,
)

@Composable
fun StackedBarChart(
    items: List<StackedBarItem>,
    enabledCategories: Set<String>,
    colors: Map<String, Color>,
    height: Dp = 200.dp,
    barWidth: Dp = 48.dp,
    format: (Float) -> String = { String.format(Locale.FRANCE, "%.0f", it) },
) {
    if (items.isEmpty()) {
        Text("Pas de données.", style = MaterialTheme.typography.bodySmall)
        return
    }

    val totals = items.map { item ->
        item.values.filterKeys { it in enabledCategories }.values.sum()
    }
    val maxV = totals.maxOrNull()?.coerceAtLeast(1e-6f) ?: 1e-6f
    val scrollState = rememberScrollState()

    // Scroller automatiquement vers les 6 derniers mois (la fin de la liste).
    LaunchedEffect(items, enabledCategories) {
        scrollState.scrollTo(scrollState.maxValue)
    }

    Column(Modifier.fillMaxWidth()) {
        Text(
            "max " + format(maxV),
            style = MaterialTheme.typography.labelSmall,
            color = Color.Gray,
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val visibleWidth = maxWidth
            val actualBarWidth = (visibleWidth / 6).coerceAtLeast(barWidth)
            val totalWidth = actualBarWidth * items.size

            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState)
            ) {
                Column(Modifier.width(totalWidth)) {
                    Canvas(Modifier.fillMaxWidth().height(height)) {
                        val left = 6.dp.toPx()
                        val bottom = 4.dp.toPx()
                        val top = 4.dp.toPx()
                        val plotW = size.width - left * 2
                        val plotH = size.height - top - bottom

                        drawLine(
                            Color.LightGray,
                            Offset(left, top + plotH),
                            Offset(left + plotW, top + plotH),
                            1f,
                        )

                        val n = items.size
                        val w = plotW / n

                        items.forEachIndexed { i, item ->
                            val x = left + w * i + w * 0.15f
                            val bw = w * 0.7f

                            var currentY = top + plotH
                            val activeCategories = item.values.filterKeys { it in enabledCategories }

                            activeCategories.forEach { (cat, valFloat) ->
                                val segH = plotH * (valFloat / maxV).coerceIn(0f, 1f)
                                if (segH > 0.5f) {
                                    val segColor = colors[cat] ?: Color(0xFF757575)
                                    val segTop = currentY - segH
                                    drawRoundRect(
                                        color = segColor,
                                        topLeft = Offset(x, segTop),
                                        size = Size(bw, segH),
                                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                                    )
                                    currentY = segTop
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 6.dp)) {
                        items.forEach { item ->
                            Box(Modifier.width(actualBarWidth)) {
                                Text(
                                    text = item.label,
                                    modifier = Modifier.fillMaxWidth(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.Gray,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Barres verticales simples
// ---------------------------------------------------------------------------

data class BarItem(val label: String, val value: Float, val color: Color)

@Composable
fun SimpleBarChart(
    items: List<BarItem>,
    height: Dp = 200.dp,
    barWidth: Dp = 32.dp,
    format: (Float) -> String = { String.format(Locale.FRANCE, "%.0f", it) },
) {
    if (items.isEmpty()) {
        Text("Pas de données.", style = MaterialTheme.typography.bodySmall)
        return
    }
    val maxV = items.maxOf { it.value }.coerceAtLeast(1e-6f)
    val scrollState = rememberScrollState()

    LaunchedEffect(items) {
        scrollState.scrollTo(scrollState.maxValue)
    }

    Column(Modifier.fillMaxWidth()) {
        Text(
            "max " + format(maxV),
            style = MaterialTheme.typography.labelSmall,
            color = Color.Gray,
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val visibleWidth = maxWidth
            val actualBarWidth = (visibleWidth / 6).coerceAtLeast(barWidth)
            val totalWidth = actualBarWidth * items.size

            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState)
            ) {
                Column(Modifier.width(totalWidth)) {
                    Canvas(Modifier.fillMaxWidth().height(height)) {
                        val left = 6.dp.toPx()
                        val bottom = 4.dp.toPx()
                        val top = 4.dp.toPx()
                        val plotW = size.width - left * 2
                        val plotH = size.height - top - bottom
                        drawLine(
                            Color.LightGray,
                            Offset(left, top + plotH),
                            Offset(left + plotW, top + plotH),
                            1f,
                        )
                        val n = items.size
                        val w = plotW / n
                        items.forEachIndexed { i, item ->
                            val x = left + w * i + w * 0.15f
                            val bw = w * 0.7f
                            val h = plotH * (item.value / maxV).coerceIn(0f, 1f)
                            if (h > 0.5f) {
                                drawRoundRect(
                                    item.color,
                                    Offset(x, top + plotH - h),
                                    Size(bw, h),
                                    CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                                )
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 6.dp)) {
                        items.forEach { item ->
                            Box(Modifier.width(actualBarWidth)) {
                                Text(
                                    text = item.label,
                                    modifier = Modifier.fillMaxWidth(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.Gray,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Courbes multi-séries
// ---------------------------------------------------------------------------

data class LineSeries(val name: String, val color: Color,
                      val points: List<Pair<Float, Float>>)

@Composable
fun SimpleLineChart(
    series: List<LineSeries>,
    xLabels: List<String>? = null,
    yFormat: (Float) -> String = { String.format(Locale.FRANCE, "%.1f", it) },
    height: Dp = 220.dp,
) {
    val all = series.flatMap { it.points }
    if (all.isEmpty()) {
        Text("Pas de données.", style = MaterialTheme.typography.bodySmall)
        return
    }
    val xs = all.map { it.first }
    val ys = all.map { it.second }
    val xMin = xs.min()
    val xSpan = (xs.max() - xMin).coerceAtLeast(1f)
    var yMin = ys.min()
    var yMax = ys.max()
    if (yMax - yMin < 1e-6f) {
        yMin -= 1f
        yMax += 1f
    }
    val pad = (yMax - yMin) * 0.08f
    yMin -= pad
    yMax += pad

    Column(Modifier.fillMaxWidth()) {
        // Légende.
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            series.forEach { s ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(s.color))
                    Text(s.name, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        // Grille + courbes (les libellés Y max/min en dessous, alignés sur la marge).
        val left = 38.dp
        Canvas(Modifier.fillMaxWidth().height(height).padding(start = left)) {
            val plotW = size.width
            val plotH = size.height
            val mapX = { x: Float -> (x - xMin) / xSpan * plotW }
            val mapY = { y: Float -> plotH - (y - yMin) / (yMax - yMin) * plotH }
            repeat(5) { i ->
                val y = plotH * i / 4f
                drawLine(Color.LightGray, Offset(0f, y), Offset(plotW, y), 1f)
            }
            series.forEach { s ->
                if (s.points.isEmpty()) return@forEach
                if (s.points.size == 1) {
                    val p = s.points[0]
                    drawCircle(s.color, 3.dp.toPx(), Offset(mapX(p.first), mapY(p.second)))
                    return@forEach
                }
                val path = Path().apply {
                    s.points.forEachIndexed { i, p ->
                        if (i == 0) moveTo(mapX(p.first), mapY(p.second))
                        else lineTo(mapX(p.first), mapY(p.second))
                    }
                }
                drawPath(path, s.color, style = Stroke(width = 2.dp.toPx()))
                s.points.forEach { p ->
                    drawCircle(s.color, 2.5.dp.toPx(), Offset(mapX(p.first), mapY(p.second)))
                }
            }
        }
        // Libellés X.
        Row(Modifier.fillMaxWidth().padding(start = left)) {
            if (xLabels != null) {
                val step = ceil(xLabels.size / 8f).toInt().coerceAtLeast(1)
                xLabels.forEachIndexed { i, l ->
                    Box(Modifier.weight(1f)) {
                        if (i % step == 0) {
                            Text(
                                text = l,
                                modifier = Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.Gray,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        Text(
            "max " + yFormat(yMax),
            modifier = Modifier.width(left).padding(end = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = Color.Gray,
        )
        Text(
            yFormat(yMin),
            modifier = Modifier.width(left).padding(end = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = Color.Gray,
        )
    }
}

// ---------------------------------------------------------------------------
// Barres de zones cardiaques (horizontales, bpm)
// ---------------------------------------------------------------------------

data class HrZoneBar(val name: String, val lo: Double, val hi: Double)

@Composable
fun ZoneBars(zones: List<HrZoneBar>, colors: List<Color>) {
    if (zones.isEmpty()) return
    val lo = zones.minOf { it.lo } - 3.0
    val hi = zones.maxOf { it.hi } + 3.0
    val span = (hi - lo).coerceAtLeast(1.0)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Z5 en haut, Z1 en bas (comme sur le tableau de bord).
        for (i in zones.indices.reversed()) {
            val z = zones[i]
            val color = colors[i % colors.size]
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    z.name,
                    modifier = Modifier.width(36.dp),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
                BoxWithConstraints(Modifier.weight(1f).height(20.dp)) {
                    val total = maxWidth
                    val x0 = ((z.lo - lo) / span).toFloat().coerceIn(0f, 1f)
                    val w = ((z.hi - z.lo) / span).toFloat().coerceIn(0.01f, 1f)
                    Box(
                        Modifier
                            .offset(x = total * x0)
                            .width(total * w)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(6.dp))
                            .background(color)
                    )
                }
                Text(
                    "${z.lo.toInt()}–${z.hi.toInt()} bpm",
                    modifier = Modifier.width(76.dp).padding(start = 6.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray,
                )
            }
        }
    }
}
