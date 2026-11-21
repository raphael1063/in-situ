package com.lrlr.digphotocheck.ui

import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lrlr.digphotocheck.data.CheckStatus
import com.lrlr.digphotocheck.data.PhotoRecord
import com.lrlr.digphotocheck.data.RecordState
import com.lrlr.digphotocheck.data.SiteGuide
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.KeyboardType
import com.lrlr.digphotocheck.data.ShotTypes
import com.lrlr.digphotocheck.data.compass8
import com.lrlr.digphotocheck.data.shotLabel
import java.io.File
import java.util.concurrent.Executors

/**
 * Laid out like the phone's own camera so field crews feel at home: viewfinder in the middle, shot-type "modes" in a
 * row above the shutter, shutter centred, last photo bottom-left, find type bottom-right. The top strip is the
 * photo-register line that will be written with the shot: context, shot number, direction, cloud status.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureScreen(
    guide: SiteGuide,
    cloudAllowed: Boolean,
    typeId: String,
    onType: (String) -> Unit,
    context: String,
    shot: Int,
    shotUsed: (Int) -> Boolean,
    shotPrefix: String,
    onRegisterLine: (context: String, shot: Int) -> Unit,
    shotType: String,
    onShotType: (String) -> Unit,
    last: PhotoRecord?,
    lastFile: File?,
    newFile: () -> File,
    onSaved: (File, Heading) -> Unit,
    onOpen: (PhotoRecord) -> Unit,
    onCloudChip: () -> Unit,
    heading: Heading,
) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val analyzer = remember { LiveAnalyzer() }
    val hints by analyzer.hints.collectAsStateWithLifecycle()
    val selector = remember { ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build() }
    // Display rotation at composition time: the activity is recreated on rotation, so use cases are rebuilt for the
    // new orientation and the saved JPEG and the preview keep the same upright framing (safe frame = saved frame).
    @Suppress("DEPRECATION")
    val rotation = remember { (ctx.getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.rotation }
    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val capture = remember { ImageCapture.Builder().setResolutionSelector(selector).setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setTargetRotation(rotation).build() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editLine by remember { mutableStateOf(context.isBlank()) }
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER; implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    val exec = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(owner) {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().setResolutionSelector(selector).setTargetRotation(rotation).build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setResolutionSelector(selector).setTargetRotation(rotation)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build().also { it.setAnalyzer(exec, analyzer) }
            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture, analysis)
            }.onFailure { error = "Camera unavailable: ${it.message}"; Log.e("DigCapture", "bind", it) }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { runCatching { future.get().unbindAll() } }
    }

    if (editLine) RegisterLineDialog(context, shot, shotUsed, onDone = { c, n -> onRegisterLine(c, n); editLine = false },
        onCancel = if (context.isBlank()) null else ({ editLine = false }))

    val onDark = Color.White
    val hud: @Composable () -> Unit = {
        // Register line for the next shot (tap to change context or shot number).
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { editLine = true }
                .padding(horizontal = 6.dp, vertical = 4.dp)
                .semantics(mergeDescendants = true) { contentDescription = "Context ${context.ifBlank { "not set" }}, shot $shot. Change." }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(shotLabel(shotPrefix, shot), color = if (shotUsed(shot)) Field.Orange else onDark, style = Mono.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold))
                    Text("  ${context.ifBlank { "no context" }}", color = onDark, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (shotUsed(shot)) Text("  NO. USED", color = Field.Orange, style = Mono.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold))
                }
                Text(guide.site, color = onDark.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(if (heading.deg >= 0) "${compass8(heading.deg)} ${heading.label}" else "NO COMPASS", color = if (heading.reliable) onDark else Field.Orange,
                    style = Mono.copy(fontSize = 13.sp),
                    modifier = Modifier.semantics { contentDescription = if (heading.deg >= 0) "Facing ${compass8(heading.deg)}, ${heading.deg} degrees, " +
                        (if (heading.trueNorth) "true north" else "magnetic north") + if (heading.reliable) "" else ", compass needs calibration" else "No compass" })
                if (heading.deg >= 0 && !heading.reliable) Text("CALIBRATE", color = Field.Orange, style = Mono.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold))
            }
            AssistChip(onClick = onCloudChip, label = { Text(if (cloudAllowed) "CLOUD ON" else "CLOUD OFF", color = if (cloudAllowed) onDark else Field.Orange, style = Mono.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold)) },
                shape = RoundedCornerShape(3.dp),
                modifier = Modifier.semantics { contentDescription = if (cloudAllowed) "Cloud checks on for this site. Change in Settings." else "Cloud checks off for this site. Change in Settings." })
        }
    }
    val viewfinder: @Composable (Modifier) -> Unit = { mod ->
        Box(mod.clipToBounds(), contentAlignment = Alignment.Center) {
            // Fit the 4:3 frame inside the available area (whichever side limits it) and never draw outside it.
            Box(Modifier.aspectRatio(if (landscape) 4f / 3f else 3f / 4f).clipToBounds()) {
                AndroidView({ previewView }, Modifier.matchParentSize())
                WarningBanner(last, onOpen, Modifier.align(Alignment.BottomCenter))
                val findShot = ShotTypes.checksFind(shotType)
                if (findShot) SafeFrameOverlay()
                Column(Modifier.align(Alignment.TopStart).padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = if (landscape) 72.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (heading.deg >= 0 && !heading.reliable) StatusChip("Compass: move the phone in a figure 8", CheckStatus.UNKNOWN)
                    if (hints.ready) {
                        if (hints.blurry) StatusChip("Check focus", CheckStatus.WARN)
                        if (hints.dark) StatusChip("Photo looks dark", CheckStatus.WARN)
                        if (hints.scaleFound) StatusChip("Possible scale", CheckStatus.OK)
                    }
                }
                if (findShot) Text("Keep finds inside the dashed frame", color = Color.White, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).background(Color(0x66000000), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
                error?.let { Text(it, color = Color.White, modifier = Modifier.align(Alignment.Center).padding(24.dp)) }
            }
        }
    }
    val modeItem: @Composable (com.lrlr.digphotocheck.data.ShotTypes.Shot) -> Unit = { t ->
        val sel = t.id == shotType
        Text(t.short.uppercase(), color = if (sel) Field.Orange else onDark.copy(alpha = 0.75f),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal),
            modifier = Modifier.clickable(role = Role.Tab) { onShotType(t.id) }.padding(vertical = 4.dp)
                .semantics { contentDescription = t.label + if (sel) ", selected" else "" })
    }
    val shutter: @Composable () -> Unit = {
        Surface(
            shape = CircleShape, color = Color.White, border = BorderStroke(4.dp, Color(0xFF9E9E9E)),
            modifier = Modifier.size(76.dp).semantics { contentDescription = "Take photo" }.clickable(enabled = !busy, role = Role.Button) {
                busy = true
                val bearing = heading // circular mean of the last second before the shutter
                val f = newFile()
                capture.takePicture(ImageCapture.OutputFileOptions.Builder(f).build(), ContextCompat.getMainExecutor(ctx),
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(output: ImageCapture.OutputFileResults) { busy = false; onSaved(f, bearing) }
                        override fun onError(e: ImageCaptureException) { busy = false; error = "Photo not saved: ${e.message}" }
                    })
            },
        ) {}
    }

    if (landscape) {
        // Landscape: viewfinder on the left, controls in a column on the right (like the phone's own camera).
        // The register line sits over the top of the preview so the 4:3 frame gets the full height; shot types are a
        // scrollable strip beside the shutter column, so all six stay reachable on short screens.
        Row(Modifier.fillMaxSize().background(Color.Black)) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                viewfinder(Modifier.fillMaxSize())
                Box(Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f))) { hud() }
            }
            Column(Modifier.width(112.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                ShotTypes.all.forEach { modeItem(it) }
            }
            Column(Modifier.width(132.dp).fillMaxHeight().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween) {
                LastThumb(last, lastFile, onOpen, vertical = true)
                shutter()
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) { if (ShotTypes.checksFind(shotType)) FindTypeButton(guide, typeId, onType) }
            }
        }
    } else Column(Modifier.fillMaxSize().background(Color.Black)) {
        hud()
        viewfinder(Modifier.weight(1f).fillMaxWidth())
        // Shot types as camera "modes".
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp)) { ShotTypes.all.forEach { modeItem(it) } }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { LastThumb(last, lastFile, onOpen) }
            shutter()
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { if (ShotTypes.checksFind(shotType)) FindTypeButton(guide, typeId, onType) }
        }
    }
}

/** Context and shot number for the next photo, like the current line of a paper photo register. */
@Composable
private fun RegisterLineDialog(context: String, shot: Int, shotUsed: (Int) -> Boolean, onDone: (String, Int) -> Unit, onCancel: (() -> Unit)?) {
    var c by remember { mutableStateOf(context) }
    var n by remember { mutableStateOf(shot.toString()) }
    val num = n.toIntOrNull()
    AlertDialog(
        onDismissRequest = { onCancel?.invoke() },
        title = { Text("Photo register") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(c, { c = it }, keyboardOptions = DoneOptions, keyboardActions = doneActions(), label = { Text("Context / trench") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(n, { n = it.filter(Char::isDigit).take(5) }, keyboardActions = doneActions(), label = { Text("Next shot number") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = androidx.compose.ui.text.input.ImeAction.Done), modifier = Modifier.fillMaxWidth(),
                    supportingText = { if (num != null && shotUsed(num)) Text("Shot $num is already in the register for this site.") })
            }
        },
        confirmButton = { Button({ onDone(c.trim(), num ?: shot) }, enabled = c.isNotBlank() && (num ?: 0) > 0) { Text("Set") } },
        dismissButton = { if (onCancel != null) TextButton(onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun FindTypeButton(guide: SiteGuide, typeId: String, onType: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { open = true }.padding(6.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Expected find: ${guide.type(typeId).label}. Change." },
            horizontalAlignment = Alignment.End) {
            Text("Expected find", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
            Text(guide.type(typeId).label, color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
        DropdownMenu(open, { open = false }) {
            guide.types.forEach { t -> DropdownMenuItem(text = { Text(t.label) }, onClick = { onType(t.id); open = false }) }
        }
    }
}

@Composable
private fun LastThumb(r: PhotoRecord?, file: File?, onOpen: (PhotoRecord) -> Unit, vertical: Boolean = false) {
    if (r == null || file == null) { if (vertical) Spacer(Modifier.size(56.dp)); return }
    val bmp = rememberPhoto(file, 160)
    val warnings = r.checks.count { it.status == CheckStatus.WARN || it.status == CheckStatus.UNKNOWN }
    val label = when {
        r.state == RecordState.CHECKING -> "Checking…"
        r.needsReview -> if (warnings == 1) "1 warning" else "$warnings warnings"
        else -> "Looks good"
    }
    val thumb: @Composable () -> Unit = {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))) {
            bmp?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
        }
    }
    val text: @Composable () -> Unit = { Text(label, style = MaterialTheme.typography.labelMedium, color = if (r.needsReview) Field.Orange else Color.White, maxLines = 1) }
    val mod = Modifier.clickable(role = Role.Button) { onOpen(r) }.semantics(mergeDescendants = true) { contentDescription = "Last photo, $label. Open results." }
    if (vertical) Column(mod, horizontalAlignment = Alignment.CenterHorizontally) { thumb(); Spacer(Modifier.size(4.dp)); text() }
    else Row(mod, verticalAlignment = Alignment.CenterVertically) { thumb(); Spacer(Modifier.size(8.dp)); text() }
}

/**
 * Checks run in the background while the photographer keeps shooting; when the last photo's checks finish with a
 * warning, a strip shows over the viewfinder for a few seconds so it can be retaken while the scene is still there.
 */
@Composable
private fun WarningBanner(r: PhotoRecord?, onOpen: (PhotoRecord) -> Unit, modifier: Modifier) {
    var shown by androidx.compose.runtime.remember { mutableStateOf<PhotoRecord?>(null) }
    androidx.compose.runtime.LaunchedEffect(r?.id, r?.state) {
        if (r != null && r.needsReview && System.currentTimeMillis() - r.createdAt < 120_000) { shown = r; kotlinx.coroutines.delay(7_000); shown = null }
    }
    val s = shown ?: return
    val first = s.checks.firstOrNull { it.status == CheckStatus.WARN } ?: s.checks.firstOrNull { it.status == CheckStatus.UNKNOWN }
    androidx.compose.material3.Surface(color = Field.Graphite.copy(alpha = 0.92f), contentColor = Color.White, shape = RoundedCornerShape(4.dp),
        modifier = modifier.padding(10.dp).fillMaxWidth().clickable(role = Role.Button) { onOpen(s) }) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(Field.Orange))
            Spacer(Modifier.size(10.dp))
            Text("#${s.shotLabel.removePrefix("#")} · ${first?.text ?: "Needs review"}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text("Open", style = MaterialTheme.typography.labelLarge, color = Field.Orange)
        }
    }
}
