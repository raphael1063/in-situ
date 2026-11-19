package com.lrlr.digphotocheck.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.lrlr.digphotocheck.data.CheckStatus
import com.lrlr.digphotocheck.data.Decision
import com.lrlr.digphotocheck.data.PhotoRecord
import com.lrlr.digphotocheck.data.RecordState
import com.lrlr.digphotocheck.data.ShotTypes
import com.lrlr.digphotocheck.data.compass8
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Photo register for the site, the list field teams already keep on paper or in recording apps: grouped by context,
 * one line per shot (number, shot type, direction, time, expected find) plus what the checks found. Search by shot
 * number, duplicate numbers flagged, CSV export.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun RegisterScreen(
    site: String,
    records: List<PhotoRecord>,
    duplicates: Set<String>,
    fileOf: (PhotoRecord) -> File,
    labelOf: (String) -> String,
    onOpen: (PhotoRecord) -> Unit,
    onExport: () -> Unit,
    linkOf: (PhotoRecord) -> String?,
    onBeforeMovingOn: () -> Unit,
    onImport: () -> Unit,
    importMsg: String?,
) {
    var reviewOnly by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val review = records.count { it.needsReview }
    val checking = records.count { it.state == RecordState.CHECKING }
    val shown = records
        .filter { !reviewOnly || it.needsReview }
        .filter { query.isBlank() || it.shot.toString().contains(query.trimStart('0').ifEmpty { "0" }) || it.shotLabel.contains(query, true) }
        .sortedWith(compareByDescending<PhotoRecord> { it.shot }.thenByDescending { it.createdAt })
    val groups = shown.groupBy { it.context }

    Column(Modifier.fillMaxSize()) {
        // Toolbar: site, counts, actions.
        Column(Modifier.fillMaxWidth().background(Field.Graphite).padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("PHOTO REGISTER", style = MaterialTheme.typography.labelLarge, color = Color.White, modifier = Modifier.weight(1f))
                Text("${records.size} shots · $review to review" + if (checking > 0) " · $checking checking" else "", style = Mono.copy(fontSize = 12.sp), color = Color(0xFFB9C0C8))
            }
            Text(site, style = MaterialTheme.typography.bodySmall, color = Color(0xFFB9C0C8), maxLines = 1)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToolButton("Before moving on", primary = true, onClick = onBeforeMovingOn, modifier = Modifier.weight(1.4f))
                ToolButton("Import camera", onClick = onImport, modifier = Modifier.weight(1f))
                ToolButton("Export", onClick = onExport, enabled = records.isNotEmpty(), modifier = Modifier.weight(0.8f))
            }
        }
        importMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it.uppercase().filter { c -> c.isLetterOrDigit() || c == '-' }.take(8) }, singleLine = true,
                placeholder = { Text("Shot no.") }, textStyle = Mono, shape = RoundedCornerShape(3.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii), modifier = Modifier.weight(1f))
            FilterChip(!reviewOnly, { reviewOnly = false }, { Text("All") }, shape = RoundedCornerShape(3.dp))
            FilterChip(reviewOnly, { reviewOnly = true }, { Text("To review $review") }, shape = RoundedCornerShape(3.dp))
        }
        if (shown.isEmpty()) Text(when { query.isNotBlank() -> "No shot matches $query."; reviewOnly -> "Nothing to review."; else -> "No photos in the register yet." },
            modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn {
            groups.forEach { (ctx, rows) ->
                stickyHeader(key = "h-$ctx") {
                    Row(Modifier.fillMaxWidth().background(Color(0xFFDDE0E3)).padding(horizontal = 16.dp, vertical = 5.dp)) {
                        Text(if (ctx.isBlank()) "NO CONTEXT" else "CTX $ctx", style = Mono.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold), modifier = Modifier.weight(1f))
                        Text("${rows.size}", style = Mono.copy(fontSize = 13.sp), color = Field.Steel)
                    }
                }
                items(rows, key = { it.id }) { r -> RegisterRow(r, r.shotLabel in duplicates, fileOf(r), labelOf(r.type), linkOf(r)) { onOpen(r) }; HorizontalDivider(color = Field.Line) }
            }
        }
    }
}

@Composable
fun ToolButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true) {
    androidx.compose.material3.Button(onClick, modifier.height(38.dp), enabled = enabled, shape = RoundedCornerShape(3.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
            containerColor = if (primary) Field.Orange else Color(0xFF3A4048), contentColor = Color.White)) {
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RegisterRow(r: PhotoRecord, duplicate: Boolean, file: File, findLabel: String, link: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        val bmp = rememberPhoto(file, 160)
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFFDDE0E3))) {
            bmp?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(Date(r.createdAt))
            Row {
                Text(r.shotLabel.removePrefix("#"), style = Mono.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold), modifier = Modifier.width(72.dp))
                Text(ShotTypes.of(r.shotType).short.uppercase(), style = Mono.copy(fontSize = 13.sp), modifier = Modifier.width(72.dp))
                Text(r.bearingLabel, style = Mono.copy(fontSize = 13.sp), color = if (r.bearingReliable || r.bearingEdited) Field.Ink else Field.Orange, modifier = Modifier.width(96.dp))
                Text(time, style = Mono.copy(fontSize = 13.sp), color = Field.Steel)
            }
            val (status, color) = when {
                r.state == RecordState.CHECKING -> "CHECKING" to Field.Steel
                r.decision == Decision.RETAKE -> "RETAKEN" to Field.Steel
                r.decision == Decision.KEPT -> "REVIEWED" to Field.OkFg
                r.notCheckedOnDevice -> "NOT CHECKED" to Field.UnkFg
                r.needsReview -> "REVIEW" to Field.WarnFg
                else -> "OK" to Field.OkFg
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(status, style = Mono.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = color, modifier = Modifier.align(Alignment.CenterVertically))
                if (duplicate) StatusChip("Duplicate no.", CheckStatus.WARN)
                val issues = r.checks.filter { it.status == CheckStatus.WARN || it.status == CheckStatus.UNKNOWN }
                if (r.decision == Decision.NONE) issues.firstOrNull()?.let { StatusChip(it.text, it.status) }
                if (r.decision == Decision.NONE && issues.size > 1) Text("+${issues.size - 1}", style = Mono.copy(fontSize = 12.sp), color = Field.Steel,
                    modifier = Modifier.align(Alignment.CenterVertically))
            }
            val meta = listOfNotNull(if (r.origin == "camera") "camera ${r.originalName}" else null,
                if (ShotTypes.checksFind(r.shotType)) findLabel else null, link).joinToString(" · ")
            if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall, color = Field.Steel, maxLines = 1)
        }
    }
}
