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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.lrlr.digphotocheck.data.ShotTypes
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

private val ORDER = listOf("board", "scale", "north", "type", "frame", "focus", "light")

/** The one thing to do about a photo, worst problem first (shown above the details). */
fun nextAction(r: PhotoRecord): String? {
    if (r.state == RecordState.CHECKING) return null
    val c = r.checks.associateBy { it.key }
    fun warn(k: String) = c[k]?.status == CheckStatus.WARN
    return when {
        r.notCheckedOnDevice -> "Not checked on this phone. The photo is saved; look at it yourself before moving on."
        c["board"]?.text?.startsWith("Board reads") == true -> "ID board doesn't match the context (${r.context}). Fix the board or the register line, then retake."
        c["frame"]?.text == "Possibly cut off" -> "A find may be cut off. Step back or re-centre and retake."
        c["board"]?.text == "ID board not read" -> "ID board not read. Put the board (site code and context) in view, facing the camera, and retake."
        warn("scale") -> "Scale not confirmed. Put a scale or ranging rod in view and retake if there isn't one."
        warn("north") -> "North arrow not confirmed. Place it just above the scale, pointing north, and retake if there is none."
        warn("focus") -> "May be blurry. Hold steady, tap to focus and retake."
        warn("type") -> "The expected find couldn't be confirmed. Check it is in view and not covered."
        c["frame"]?.text == "Add margin" -> "Leave a little more space around the find next time."
        warn("light") -> "Looks dark. Shade the area evenly or wait for steady light."
        r.hasIssues -> "Some checks couldn't decide. Have a quick look."
        else -> null
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ResultScreen(r: PhotoRecord, file: File, typeLabel: String, link: String?, onEditLine: (String, String, Int?) -> Unit,
                 onRetake: () -> Unit, onKeep: () -> Unit, onRecheck: () -> Unit) {
    val bmp = rememberPhoto(file, 1200)
    var details by rememberSaveable(r.id) { mutableStateOf(false) }
    var edit by rememberSaveable(r.id) { mutableStateOf(false) }
    if (edit) LineEditDialog(r, onDone = { c, p, b -> onEditLine(c, p, b); edit = false }, onCancel = { edit = false })
    val action = nextAction(r)
    // Wide windows (landscape, unfolded foldables, tablets): photo on the left, findings and actions on the right.
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
    val photo: @Composable (Modifier) -> Unit = { mod ->
        val ratio = bmp?.let { it.width.toFloat() / it.height } ?: (3f / 4f)
        Box(mod.aspectRatio(ratio, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(2.dp)).background(Color.Black)) {
            bmp?.let { Image(it.asImageBitmap(), "Saved photo", contentScale = ContentScale.Fit, modifier = Modifier.matchParentSize()) }
            if (bmp != null && ShotTypes.checksFind(r.shotType)) SafeFrameOverlay(findBoxes = r.findBoxes, scaleBox = r.scaleBox)
        }
    }
    Row(Modifier.fillMaxSize()) {
    if (wide) Box(Modifier.weight(1.1f).fillMaxHeight().background(Color.Black), contentAlignment = Alignment.Center) { photo(Modifier) }
    Column(Modifier.weight(1f).fillMaxHeight()) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            when {
                r.state == RecordState.CHECKING -> "Saved · checking…"
                action != null -> "Saved · needs a look"
                else -> "Saved · looks good"
            },
            style = MaterialTheme.typography.headlineSmall,
        )
        if (action != null) Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(4.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Field.WarnFg.copy(alpha = 0.4f))) {
            Text(action, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(12.dp))
        }
        Text((if (r.shot > 0) "${r.shotLabel} · " else "") + "${ShotTypes.of(r.shotType).label} · Ctx ${r.context.ifBlank { "—" }}" +
            (if (ShotTypes.checksFind(r.shotType)) " · $typeLabel" else "") + " · ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(r.createdAt))}",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        link?.let { Text(it, style = MaterialTheme.typography.labelLarge) }
        if (r.origin == "camera") Text("Camera photo · original ${r.originalName}" + (if (r.camera.isNotBlank()) " · ${r.camera}" else "") +
            (if (r.imageSize.isNotBlank()) " · ${r.imageSize}" else "") + " · checks ran on smaller copies (up to 1600 px), so fine focus is not confirmed",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(listOfNotNull(
            if (r.bearing >= 0) "Facing ${r.bearingLabel}" + (if (r.bearingTrue) " (true north)" else " (magnetic north)") +
                (if (r.bearingEdited) "" else if (!r.bearingReliable) " · compass was not calibrated, check it" else " · phone sensor, suggested") else "Direction not set",
            r.photographer.takeIf { it.isNotBlank() }?.let { "by $it" },
            r.caption.takeIf { it.isNotBlank() }).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall)
        TextButton({ edit = true }) { Text("Edit register line (caption, photographer, direction)") }
        if (!wide) photo(Modifier.heightIn(max = 240.dp).align(Alignment.CenterHorizontally))
        val checks = r.checks.sortedBy { ORDER.indexOf(it.key) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            checks.forEach { c -> StatusChip(c.text, c.status) }
        }
        TextButton({ details = !details }) { Text(if (details) "Hide details" else "Details: where each check ran, timings") }
        if (details) {
            checks.forEach { c ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("${c.title} · ${if (c.status == CheckStatus.RUNNING) "running" else c.source.label}" + if (c.ms > 0) " · ${"%.1f".format(c.ms / 1000.0)} s" else "",
                        style = MaterialTheme.typography.labelLarge)
                    if (c.detail.isNotBlank() && c.status != CheckStatus.RUNNING)
                        Text(c.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (r.state == RecordState.DONE) Text("All checks: ${"%.1f".format(r.totalMs / 1000.0)} s · Cloud ${if (r.cloudAllowed) "allowed" else "off"} for this site",
                style = MaterialTheme.typography.bodySmall)
            if (r.state == RecordState.DONE && r.hasIssues) TextButton(onRecheck) { Text("Run checks again") }
        }
        Text("Checks are guidance only. The photo is already saved and is never deleted here.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (r.decision != Decision.NONE) Text(if (r.decision == Decision.KEPT) "Marked reviewed" else "Retake taken (this original is kept)", style = MaterialTheme.typography.labelMedium)
    }
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onRetake, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(3.dp)) { Text("Retake") }
        Button(onKeep, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(3.dp)) { Text(if (action == null) "Done" else "Mark reviewed") }
    }
    }
    }
}

@Composable
private fun LineEditDialog(r: PhotoRecord, onDone: (String, String, Int?) -> Unit, onCancel: () -> Unit) {
    var caption by rememberSaveable { mutableStateOf(r.caption) }
    var who by rememberSaveable { mutableStateOf(r.photographer) }
    var deg by rememberSaveable { mutableStateOf(if (r.bearing >= 0) r.bearing.toString() else "") }
    val b = deg.toIntOrNull()?.takeIf { it in 0..359 }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Register line ${r.shotLabel}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(caption, { caption = it }, label = { Text("Caption / description") }, modifier = Modifier.fillMaxWidth())
                androidx.compose.material3.OutlinedTextField(who, { who = it }, label = { Text("Photographer") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                androidx.compose.material3.OutlinedTextField(deg, { deg = it.filter(Char::isDigit).take(3) }, singleLine = true,
                    label = { Text("Direction (degrees from north)") }, modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text(if (deg.isNotEmpty() && b == null) "0 to 359" else if (r.bearingEdited) "Entered by hand" else "From the phone sensor (magnetic north). Correct it if needed.") })
            }
        },
        confirmButton = { Button({ onDone(caption, who, b) }, enabled = deg.isEmpty() || b != null) { Text("Save") } },
        dismissButton = { TextButton(onCancel) { Text("Cancel") } },
    )
}
