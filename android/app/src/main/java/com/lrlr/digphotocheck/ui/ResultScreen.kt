package com.lrlr.digphotocheck.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.lrlr.digphotocheck.data.CheckSource
import com.lrlr.digphotocheck.data.CheckStatus
import com.lrlr.digphotocheck.data.Decision
import com.lrlr.digphotocheck.data.PhotoRecord
import com.lrlr.digphotocheck.data.RecordState
import java.io.File
import java.text.DateFormat
import java.util.Date

private val ORDER = listOf("scale", "type", "frame", "focus", "light")

@Composable
fun ResultScreen(r: PhotoRecord, file: File, typeLabel: String, onRetake: () -> Unit, onKeep: () -> Unit, onRecheck: () -> Unit) {
    val bmp = rememberPhoto(file, 1200)
    Column(Modifier.fillMaxSize()) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            when {
                r.state == RecordState.CHECKING -> "Saved. Checking…"
                r.needsReview -> "Saved. Please take a look"
                else -> "Saved. Looks good"
            },
            style = MaterialTheme.typography.headlineSmall,
        )
        Text("$typeLabel · ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(r.createdAt))} · Cloud ${if (r.cloudAllowed) "on" else "off"} for this site",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val ratio = bmp?.let { it.width.toFloat() / it.height } ?: (3f / 4f)
        Box(Modifier.heightIn(max = 240.dp).align(Alignment.CenterHorizontally).aspectRatio(ratio, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
            bmp?.let { Image(it.asImageBitmap(), "Saved photo", contentScale = ContentScale.Fit, modifier = Modifier.matchParentSize()) }
            if (bmp != null) SafeFrameOverlay(findBoxes = r.findBoxes, scaleBox = r.scaleBox)
        }
        Text("Checks are guidance only. The photo is already saved.", style = MaterialTheme.typography.bodySmall)
        val checks = r.checks.sortedBy { ORDER.indexOf(it.key) }
        checks.forEach { c ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(c.title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 4.dp))
                    StatusChip(c.text, c.status, sub = if (c.status == CheckStatus.RUNNING || c.source == CheckSource.NONE) null else c.source.label)
                }
                if (c.detail.isNotBlank() && c.status != CheckStatus.RUNNING)
                    Text(c.detail + if (c.ms > 0) " · ${"%.1f".format(c.ms / 1000.0)} s" else "", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (r.state == RecordState.DONE) Text("All checks: ${"%.1f".format(r.totalMs / 1000.0)} s", style = MaterialTheme.typography.bodySmall)
        if (r.decision != Decision.NONE) Text(if (r.decision == Decision.KEPT) "Marked: kept" else "Marked: retake requested (original kept)", style = MaterialTheme.typography.labelMedium)
        if (r.state == RecordState.DONE && r.needsReview) TextButton(onRecheck) { Text("Run checks again") }
    }
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onRetake, Modifier.weight(1f)) { Text("Retake") }
        Button(onKeep, Modifier.weight(1f)) { Text("Keep") }
    }
    }
}
