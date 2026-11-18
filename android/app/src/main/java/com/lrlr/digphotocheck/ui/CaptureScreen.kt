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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import java.io.File
import java.util.concurrent.Executors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureScreen(
    guide: SiteGuide,
    cloudAllowed: Boolean,
    typeId: String,
    onType: (String) -> Unit,
    last: PhotoRecord?,
    lastFile: File?,
    newFile: () -> File,
    onSaved: (File) -> Unit,
    onOpen: (PhotoRecord) -> Unit,
    onCloudChip: () -> Unit,
) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val analyzer = remember { LiveAnalyzer() }
    val hints by analyzer.hints.collectAsStateWithLifecycle()
    val selector = remember { ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build() }
    val capture = remember { ImageCapture.Builder().setResolutionSelector(selector).setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER; implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    val exec = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(owner) {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().setResolutionSelector(selector).build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setResolutionSelector(selector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build().also { it.setAnalyzer(exec, analyzer) }
            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture, analysis)
            }.onFailure { error = "Camera unavailable: ${it.message}"; Log.e("DigCapture", "bind", it) }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { runCatching { future.get().unbindAll() } }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(guide.site, style = MaterialTheme.typography.titleMedium)
                Text("Site guide loaded", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AssistChip(onClick = onCloudChip, label = { Text(if (cloudAllowed) "Cloud: on" else "Cloud: off") },
                modifier = Modifier.semantics { contentDescription = if (cloudAllowed) "Cloud checks on for this site. Change in Settings." else "Cloud checks off for this site. Change in Settings." })
        }
        TypeDropdown(guide, typeId, onType)

        Box(Modifier.weight(1f, fill = false).align(Alignment.CenterHorizontally).aspectRatio(3f / 4f, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
            AndroidView({ previewView }, Modifier.matchParentSize())
            SafeFrameOverlay()
            Column(Modifier.align(Alignment.TopStart).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (hints.ready) {
                    if (hints.blurry) StatusChip("Check focus", CheckStatus.WARN)
                    if (hints.dark) StatusChip("Photo looks dark", CheckStatus.WARN)
                    if (hints.scaleFound) StatusChip("Scale found", CheckStatus.OK)
                }
            }
            Text("Keep finds inside the dashed frame", color = Color.White, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).background(Color(0x66000000), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
            error?.let { Text(it, color = Color.White, modifier = Modifier.align(Alignment.Center).padding(24.dp)) }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { LastThumb(last, lastFile, onOpen) }
            Surface(
                shape = CircleShape, color = Color.White, border = BorderStroke(5.dp, MaterialTheme.colorScheme.primary),
                modifier = Modifier.size(76.dp).semantics { contentDescription = "Take photo" }.clickable(enabled = !busy, role = Role.Button) {
                    busy = true
                    val f = newFile()
                    capture.takePicture(ImageCapture.OutputFileOptions.Builder(f).build(), ContextCompat.getMainExecutor(ctx),
                        object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(output: ImageCapture.OutputFileResults) { busy = false; onSaved(f) }
                            override fun onError(e: ImageCaptureException) { busy = false; error = "Photo not saved: ${e.message}" }
                        })
                },
            ) {}
            Spacer(Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TypeDropdown(guide: SiteGuide, typeId: String, onType: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = guide.type(typeId).label, onValueChange = {}, readOnly = true, singleLine = true,
            label = { Text("Context sheet: record type") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            guide.types.forEach { t -> DropdownMenuItem(text = { Text(t.label) }, onClick = { onType(t.id); open = false }) }
        }
    }
}

@Composable
private fun LastThumb(r: PhotoRecord?, file: File?, onOpen: (PhotoRecord) -> Unit) {
    if (r == null || file == null) return
    val bmp = rememberPhoto(file, 160)
    val label = when {
        r.state == RecordState.CHECKING -> "Checking…"
        r.needsReview -> "Needs review"
        else -> "Looks good"
    }
    Row(Modifier.clickable(role = Role.Button) { onOpen(r) }.semantics(mergeDescendants = true) { contentDescription = "Last photo, $label. Open results." },
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))) {
            bmp?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
        }
        Spacer(Modifier.size(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}
