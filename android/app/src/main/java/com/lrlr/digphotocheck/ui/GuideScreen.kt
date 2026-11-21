package com.lrlr.digphotocheck.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.width
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.ondevice.DownloadStatus
import com.google.firebase.ai.ondevice.FirebaseAIOnDevice
import com.google.firebase.ai.ondevice.OnDeviceModelStatus
import com.google.firebase.ai.type.PublicPreviewAPI
import com.lrlr.digphotocheck.Ai
import com.lrlr.digphotocheck.check.Hybrid
import com.lrlr.digphotocheck.data.SiteGuide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val CLOUD_EXPLAIN = "If the phone can't check a photo itself (for example Gemini Nano declines it or stays busy), " +
    "the photo would be sent to Google's cloud model (${Ai.CLOUD_MODEL}) for the same checks. " +
    "If you choose \"Phone only\", those photos are only saved and marked for manual review. Nothing is uploaded."

@Composable
fun GuideScreen(
    guide: SiteGuide,
    cloudAllowed: Boolean,
    onCloud: (Boolean) -> Unit,
    onUseGenerated: (typeId: String, text: String, sentence: String) -> Unit,
    onReset: () -> Unit,
    onImport: (String) -> String?,
    onSitePosition: (Double?, Double?) -> Unit = { _, _ -> },
) {
    var posDialog by remember { mutableStateOf(false) }
    if (posDialog) SitePositionDialog(guide.rules.siteLat, guide.rules.siteLon, onDone = { a, b -> onSitePosition(a, b); posDialog = false }, onCancel = { posDialog = false })
    val ctx = LocalContext.current
    var importMsg by remember { mutableStateOf<String?>(null) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importMsg = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }
            .map { onImport(it) ?: "Guide imported. It is stored on this phone and works offline." }
            .getOrElse { "Could not read the file: ${it.message}" }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).wrapContentWidth().widthIn(max = 840.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("SITE GUIDE", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.material3.OutlinedCard(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp), colors = androidx.compose.material3.CardDefaults.outlinedCardColors(containerColor = Field.Card)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(guide.site, style = MaterialTheme.typography.titleMedium)
                Text(guide.source, style = MaterialTheme.typography.bodySmall)
                Text("Stored on this phone · ${guide.types.size} record types · works offline", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                guide.types.forEach { t ->
                    var open by remember { mutableStateOf(false) }
                    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }
                        .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }.padding(vertical = 6.dp)) {
                        Text((if (open) "▾ " else "▸ ") + t.label, style = MaterialTheme.typography.titleSmall)
                        if (open) Text(t.context, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ importer.launch(arrayOf("application/json", "application/octet-stream", "*/*")) }) { Text("Import guide.json") }
                    TextButton(onReset) { Text("Reset to sample") }
                }
                importMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text("Write the guide on a computer with In Situ Desk (cloud, before fieldwork), then import it here.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        androidx.compose.material3.OutlinedCard(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp), colors = androidx.compose.material3.CardDefaults.outlinedCardColors(containerColor = Field.Card)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Project photo rules", style = MaterialTheme.typography.titleSmall)
                Text("What must be in frame for each shot type. Set on In Situ Desk and carried in guide.json.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(top = 6.dp)) {
                    Text("", modifier = Modifier.weight(1f))
                    listOf("SCALE", "BOARD", "NORTH").forEach { Text(it, style = Mono.copy(fontSize = 11.sp), color = Field.Steel, modifier = Modifier.width(56.dp)) }
                }
                com.lrlr.digphotocheck.data.ShotTypes.all.forEach { st ->
                    val r = guide.rules.rule(st.id)
                    Row(Modifier.padding(vertical = 2.dp)) {
                        Text(st.short.uppercase(), style = Mono.copy(fontSize = 13.sp), modifier = Modifier.weight(1f))
                        listOf(r.scale, r.board, r.north).forEach { n ->
                            Text(when (n) { com.lrlr.digphotocheck.data.Need.REQUIRED -> "REQ"; com.lrlr.digphotocheck.data.Need.OPTIONAL -> "opt"; else -> "—" },
                                style = Mono.copy(fontSize = 13.sp, fontWeight = if (n == com.lrlr.digphotocheck.data.Need.REQUIRED) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal),
                                color = if (n == com.lrlr.digphotocheck.data.Need.REQUIRED) Field.Ink else Field.Steel, modifier = Modifier.width(56.dp))
                        }
                    }
                }
                val decl = declinationAt(guide.rules.siteLat, guide.rules.siteLon)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (decl == null) "Bearings: magnetic north (set the site position for true north)"
                        else "Bearings: true north · site %.4f, %.4f · declination %+.1f°".format(guide.rules.siteLat, guide.rules.siteLon, decl),
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton({ posDialog = true }) { Text("Site position") }
                }
                Text("Shot numbers: " + (if (guide.rules.shotPrefix.isBlank()) "0001, 0002…" else "${guide.rules.shotPrefix}-0001, ${guide.rules.shotPrefix}-0002…") +
                    (if (guide.rules.keepHumanRemainsOnDevice) " · Human remains photos stay on this phone" else ""), style = MaterialTheme.typography.bodySmall)
            }
        }

        Text("CLOUD", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.material3.OutlinedCard(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp), colors = androidx.compose.material3.CardDefaults.outlinedCardColors(containerColor = Field.Card)) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Allow cloud checks for this site", style = MaterialTheme.typography.titleSmall)
                    Text(CLOUD_EXPLAIN, style = MaterialTheme.typography.bodySmall)
                }
                Switch(cloudAllowed, onCloud, Modifier.padding(start = 12.dp))
            }
        }
        var more by remember { mutableStateOf(false) }
        TextButton({ more = !more }) { Text(if (more) "Hide diagnostics and tools" else "Diagnostics and tools…") }
        if (more) {
            DeviceCard()
            GenerateCard(guide, onUseGenerated)
        }
    }
}

@OptIn(PublicPreviewAPI::class)
@Composable
private fun DeviceCard() {
    var status by remember { mutableStateOf("checking…") }
    var model by remember { mutableStateOf("") }
    var download by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        status = runCatching { name(FirebaseAIOnDevice.checkStatus()) }.getOrElse { "error: ${it.message}" }
        model = runCatching { Ai.model(InferenceMode.ONLY_ON_DEVICE).onDeviceExtension?.getModelName() ?: "" }.getOrElse { "" }
    }
    androidx.compose.material3.OutlinedCard(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp), colors = androidx.compose.material3.CardDefaults.outlinedCardColors(containerColor = Field.Card)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("On-device model", style = MaterialTheme.typography.titleSmall)
            Text("Gemini Nano: $status" + if (model.isNotEmpty()) " ($model)" else "", style = MaterialTheme.typography.bodySmall)
            Text("Cloud model (only with consent): ${Ai.CLOUD_MODEL}", style = MaterialTheme.typography.bodySmall)
            if (status == "DOWNLOADABLE") OutlinedButton({
                scope.launch {
                    FirebaseAIOnDevice.download().collect { ds ->
                        download = when (ds) {
                            is DownloadStatus.DownloadStarted -> "started"
                            is DownloadStatus.DownloadInProgress -> "${ds.totalBytesDownloaded / 1_000_000} MB"
                            is DownloadStatus.DownloadFailed -> "failed"
                            else -> "done"
                        }
                    }
                    status = name(FirebaseAIOnDevice.checkStatus())
                }
            }) { Text("Download on-device model") }
            if (download.isNotEmpty()) Text("Download: $download", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun name(s: OnDeviceModelStatus) = when (s) {
    OnDeviceModelStatus.AVAILABLE -> "AVAILABLE"; OnDeviceModelStatus.DOWNLOADABLE -> "DOWNLOADABLE"
    OnDeviceModelStatus.DOWNLOADING -> "DOWNLOADING"; OnDeviceModelStatus.UNAVAILABLE -> "UNAVAILABLE"; else -> s.toString()
}


/**
 * Cloud guide generation for one record type (GuideWriter). Sends the selected reference photos + the user's sentence to
 * the cloud model, only after an explicit confirmation. The answer is shown for review before it replaces the guide text.
 */
@Composable
private fun GenerateCard(guide: SiteGuide, onUse: (String, String, String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var typeId by remember { mutableStateOf(guide.types.first().id) }
    var sentence by remember(typeId) { mutableStateOf(guide.type(typeId).userSentence) }
    var uris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var confirm by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris = it }

    androidx.compose.material3.OutlinedCard(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp), colors = androidx.compose.material3.CardDefaults.outlinedCardColors(containerColor = Field.Card)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Make a guide from reference photos (cloud, before going to the field)", style = MaterialTheme.typography.titleSmall)
            Text("Pick 2–6 reference photos of one record type. They are sent to Google's cloud model only after you confirm.",
                style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                guide.types.take(5).forEach { t -> FilterChip(typeId == t.id, { typeId = t.id; result = null }, { Text(t.label.substringBefore(" ")) }) }
            }
            OutlinedTextField(sentence, { sentence = it }, Modifier.fillMaxWidth(), label = { Text("Your sentence about these finds") }, minLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Pick photos") }
                Text("${uris.size} selected", style = MaterialTheme.typography.bodySmall)
            }
            Button({ confirm = true }, enabled = uris.isNotEmpty() && !running) { Text("Generate with cloud…") }
            if (running) CircularProgressIndicator()
            result?.let {
                Text("Draft for ${guide.type(typeId).label}:", style = MaterialTheme.typography.labelLarge)
                Text(it, style = MaterialTheme.typography.bodySmall)
                if (!it.startsWith("Could not generate")) Button({ onUse(typeId, it, sentence); result = null }) { Text("Use for this type") }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Send ${uris.size} reference photos to the cloud?") },
        text = { Text("The selected photos and your sentence will be sent to Google's cloud model (${Ai.CLOUD_MODEL}) to write a guide for ${guide.type(typeId).label}. Field photos are not sent.") },
        confirmButton = {
            TextButton({
                confirm = false; running = true
                scope.launch {
                    result = runCatching {
                        val bmps = withContext(Dispatchers.IO) { uris.mapNotNull { loadScaled(ctx, it) } }
                        com.lrlr.digphotocheck.check.GuideWriter.write(bmps, emptyList(), guide.type(typeId).label, sentence).text
                    }.getOrElse { "Could not generate: ${it.message?.take(200)}" }
                    running = false
                }
            }) { Text("Send") }
        },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
    )
}

private fun loadScaled(ctx: android.content.Context, uri: Uri): Bitmap? = runCatching {
    val b = ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 4 }) }!!
    val s = 1024f / maxOf(b.width, b.height)
    if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true) else b
}.getOrNull()

@Composable
private fun SitePositionDialog(lat: Double?, lon: Double?, onDone: (Double?, Double?) -> Unit, onCancel: () -> Unit) {
    var a by remember { mutableStateOf(lat?.toString() ?: "") }
    var b by remember { mutableStateOf(lon?.toString() ?: "") }
    val la = a.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }; val lo = b.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Site position") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Used only to turn compass bearings into true-north bearings (offline magnetic declination). It is not sent anywhere.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(a, { a = it.trim() }, label = { Text("Latitude (e.g. 37.5665)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(b, { b = it.trim() }, label = { Text("Longitude (e.g. 126.9780)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { Button({ onDone(la, lo) }, enabled = (la != null && lo != null) || (a.isBlank() && b.isBlank())) { Text("Save") } },
        dismissButton = { TextButton(onCancel) { Text("Cancel") } },
    )
}
