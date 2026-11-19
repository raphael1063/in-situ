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

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Photo register", style = MaterialTheme.typography.headlineSmall)
                Text("$site · ${records.size} shots · $review need review" + if (checking > 0) " · $checking checking" else "",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onExport, enabled = records.isNotEmpty()) { Text("Export") }
        }
        androidx.compose.material3.Button(onBeforeMovingOn, Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Before moving on: check a context") }
        androidx.compose.material3.TextButton(onImport) { Text("Import photos from a camera (JPEG)…") }
        importMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it.filter(Char::isDigit).take(5) }, singleLine = true, placeholder = { Text("Shot #") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
            FilterChip(!reviewOnly, { reviewOnly = false }, { Text("All") })
            FilterChip(reviewOnly, { reviewOnly = true }, { Text("Review ($review)") })
        }
        if (shown.isEmpty()) Text(when { query.isNotBlank() -> "No shot matches #$query."; reviewOnly -> "Nothing needs review."; else -> "No photos in the register yet." },
            modifier = Modifier.padding(top = 24.dp))
        LazyColumn {
            groups.forEach { (ctx, rows) ->
                stickyHeader(key = "h-$ctx") {
                    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Text((if (ctx.isBlank()) "No context" else "Context $ctx") + " · ${rows.size}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp))
                    }
                }
                items(rows, key = { it.id }) { r -> RegisterRow(r, r.shotLabel in duplicates, fileOf(r), labelOf(r.type), linkOf(r)) { onOpen(r) }; HorizontalDivider() }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RegisterRow(r: PhotoRecord, duplicate: Boolean, file: File, findLabel: String, link: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val bmp = rememberPhoto(file, 200)
        Box(Modifier.size(72.dp).clip(RoundedCornerShape(8.dp))) {
            bmp?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val status = when {
                r.state == RecordState.CHECKING -> "Checking…"
                r.decision == Decision.RETAKE -> "Retaken"
                r.decision == Decision.KEPT -> "Reviewed"
                r.notCheckedOnDevice -> "Not checked on device — saved"
                r.needsReview -> "Needs review"
                else -> "Looks good"
            }
            Text(r.shotLabel + " · ${ShotTypes.of(r.shotType).label}" +
                if (r.bearing >= 0) " · ${compass8(r.bearing)} ${r.bearing}°" else "", style = MaterialTheme.typography.titleSmall)
            Text((if (r.origin == "camera") "Camera · " else "") + "${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(r.createdAt))}" + (if (ShotTypes.checksFind(r.shotType)) " · $findLabel" else "") + " · ${r.fileName}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (r.decision == Decision.RETAKE && link != null) link else status + (link?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (duplicate) StatusChip("Duplicate shot #", CheckStatus.WARN)
                // Main problem only; the rest is a count (details are on the photo's own screen).
                val issues = r.checks.filter { it.status == CheckStatus.WARN || it.status == CheckStatus.UNKNOWN }
                if (r.decision == Decision.NONE) issues.firstOrNull()?.let { StatusChip(it.text, it.status) }
                if (r.decision == Decision.NONE && issues.size > 1) Text("+${issues.size - 1} more", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
