package com.lrlr.digphotocheck.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.lrlr.digphotocheck.data.CheckStatus
import com.lrlr.digphotocheck.vision.Gray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Status chip: icon + text, so meaning never depends on colour alone. */
@Composable
fun StatusChip(text: String, status: CheckStatus, modifier: Modifier = Modifier, sub: String? = null) {
    val (bg, fg) = when (status) {
        CheckStatus.OK -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        CheckStatus.WARN -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        CheckStatus.UNKNOWN -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        CheckStatus.RUNNING -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusWord = when (status) { CheckStatus.OK -> "OK"; CheckStatus.WARN -> "Warning"; CheckStatus.UNKNOWN -> "Needs review"; CheckStatus.RUNNING -> "Checking" }
    Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(8.dp),
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = "$statusWord: $text" + (sub?.let { ", $it" } ?: "") }) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            when (status) {
                CheckStatus.RUNNING -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = fg)
                CheckStatus.OK -> Icon(Icons.Filled.CheckCircle, null, Modifier.size(18.dp))
                CheckStatus.WARN -> Icon(Icons.Filled.Warning, null, Modifier.size(18.dp))
                CheckStatus.UNKNOWN -> Icon(Icons.Filled.Info, null, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f, fill = false))
            if (sub != null) { Spacer(Modifier.width(6.dp)); Text(sub, style = MaterialTheme.typography.labelSmall) }
        }
    }
}

/** 5% safe frame (and optional boxes, 0-1000 [y0,x0,y1,x1]) drawn over a photo or the preview. */
@Composable
fun SafeFrameOverlay(modifier: Modifier = Modifier, findBoxes: List<IntArray> = emptyList(), scaleBox: IntArray? = null) {
    val boxColor = MaterialTheme.colorScheme.primary
    Canvas(modifier.fillMaxSize()) {
        val inset = Offset(size.width * 0.05f, size.height * 0.05f)
        drawRect(Color.White.copy(alpha = 0.9f), inset, Size(size.width * 0.9f, size.height * 0.9f),
            style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f))))
        fun box(b: IntArray, c: Color) = drawRect(c, Offset(b[1] / 1000f * size.width, b[0] / 1000f * size.height),
            Size((b[3] - b[1]) / 1000f * size.width, (b[2] - b[0]) / 1000f * size.height), style = Stroke(3.dp.toPx()))
        findBoxes.forEach { box(it, Color(0xFFFFC107)) }
        scaleBox?.let { box(it, boxColor) }
    }
}

/** Loads an upright downscaled bitmap off the main thread. */
@Composable
fun rememberPhoto(file: File, longSide: Int): Bitmap? {
    var bmp by remember(file) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file) { bmp = withContext(Dispatchers.IO) { runCatching { Gray.decodeUpright(file, longSide) }.getOrNull() } }
    return bmp
}

@Composable
fun CenteredBox(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
