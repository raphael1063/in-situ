package com.lrlr.digphotocheck

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.plus
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lrlr.digphotocheck.data.Decision
import com.lrlr.digphotocheck.ui.CLOUD_EXPLAIN
import com.lrlr.digphotocheck.ui.CaptureScreen
import com.lrlr.digphotocheck.ui.CenteredBox
import com.lrlr.digphotocheck.ui.GuideScreen
import com.lrlr.digphotocheck.ui.ResultScreen
import com.lrlr.digphotocheck.ui.RegisterScreen
import com.lrlr.digphotocheck.ui.rememberHeading
import com.lrlr.digphotocheck.data.PhotoRepository
import android.content.Intent
import androidx.core.content.FileProvider

/** Field capture flow: Capture (camera + live hints) → Result (checks on the saved photo) · Today (session list) · Guide & settings. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as DigApp
        setContent { com.lrlr.digphotocheck.ui.InSituTheme { App(app) } }
    }
}


private enum class Tab(val label: String) { CAPTURE("Camera"), TODAY("Register"), GUIDE("Site & settings") }

@Composable
private fun App(app: DigApp) {
    val ctx = LocalContext.current
    val guide by app.guides.guide.collectAsStateWithLifecycle()
    val records by app.photos.records.collectAsStateWithLifecycle()
    val consentVersion by app.consent.version.collectAsStateWithLifecycle()
    val cloud = remember(guide.site, consentVersion) { app.consent.cloudAllowed(guide.site) }
    var tab by rememberSaveable { mutableStateOf(Tab.CAPTURE) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var typeId by rememberSaveable { mutableStateOf(guide.types.first().id) }
    var context by rememberSaveable { mutableStateOf(app.photos.lastContext) }
    var shotType by rememberSaveable { mutableStateOf(app.photos.lastShotType) }
    var shotOverride by rememberSaveable { mutableStateOf<Int?>(null) }
    val debugLine by app.photos.debugLine.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(debugLine) {
        debugLine?.let { (c, st, t) ->
            if (c.isNotBlank()) { context = c; app.photos.lastContext = c }
            if (st.isNotBlank()) { shotType = st; app.photos.lastShotType = st }
            if (t.isNotBlank() && guide.types.any { it.id == t }) typeId = t
        }
    }
    var retakeOf by rememberSaveable { mutableStateOf("") }
    var beforeMovingOn by rememberSaveable { mutableStateOf(false) }
    var importMsg by remember { mutableStateOf<String?>(null) }
    val exportState by app.photos.export.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(exportState) {
        when (val e = exportState) {
            is PhotoRepository.ExportState.Running -> importMsg = if (e.total == 0) "Preparing export…" else "Preparing export: ${e.done} of ${e.total} photos…"
            is PhotoRepository.ExportState.Failed -> { importMsg = "Export failed: ${e.message}. Free some storage and try again."; app.photos.export.value = null }
            is PhotoRepository.ExportState.Ready -> {
                importMsg = null; app.photos.export.value = null
                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", e.file)
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip")
                    .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, "Photo register — ${guide.site}")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Export photos and register"))
            }
            null -> {}
        }
    }
    val importCamera = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val n = app.photos.importCameraPhotos(uris, PhotoRepository.CaptureMeta(typeId, guide.site, cloud == true, context,
                shotOverride ?: 0, shotType, -1, shotPrefix = guide.rules.shotPrefix))
            shotOverride = null
            importMsg = "Imported $n camera photo(s) into context ${context.ifBlank { "—" }} as ${ShotTypesLabel(shotType)}. Checks are running."
        }
    }
    fun linkOf(r: com.lrlr.digphotocheck.data.PhotoRecord): String? {
        val orig = records.firstOrNull { it.id == r.retakeOf }
        val newer = records.firstOrNull { it.retakeOf == r.id }
        return orig?.let { "Retake of ${it.shotLabel}" } ?: newer?.let { "Retaken as ${it.shotLabel}" }
    }
    val prefix = guide.rules.shotPrefix
    val shot = shotOverride ?: app.photos.nextShot(guide.site, records, prefix)
    // Kept running at app level so the direction is already settled when the camera tab comes back from a result.
    val heading by rememberHeading(guide.rules.siteLat, guide.rules.siteLon)
    var camGranted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val askCam = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { camGranted = it }

    // Before the session starts: ask once per site whether photos may go to the cloud.
    if (cloud == null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Allow cloud checks for this site?") },
            text = { Text("Site: ${guide.site}\n\n$CLOUD_EXPLAIN\n\nYou can change this later in Site & settings.") },
            confirmButton = { Button({ app.consent.set(guide.site, true) }) { Text("Allow cloud") } },
            dismissButton = { TextButton({ app.consent.set(guide.site, false) }) { Text("Phone only") } },
        )
    }

    // Landscape camera: hide the system bars so the 4:3 preview gets the full height (swipe from an edge shows them).
    val hostActivity = androidx.activity.compose.LocalActivity.current ?: return
    val landscapeNow = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    DisposableEffect(tab, landscapeNow, openId, beforeMovingOn) {
        val c = androidx.core.view.WindowCompat.getInsetsController(hostActivity.window, hostActivity.window.decorView)
        val bars = androidx.core.view.WindowInsetsCompat.Type.systemBars()
        if (tab == Tab.CAPTURE && landscapeNow && openId == null && !beforeMovingOn) {
            c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; c.hide(bars)
        } else c.show(bars)
        onDispose { }
    }
    val open = openId?.let { id -> records.firstOrNull { it.id == id } }
    if (open != null) {
        BackHandler { openId = null }
        Scaffold(containerColor = com.lrlr.digphotocheck.ui.Field.Graphite, contentColor = MaterialTheme.colorScheme.onBackground) { pad ->
            Box(Modifier.padding(pad).background(MaterialTheme.colorScheme.background)) {
                ResultScreen(open, app.photos.file(open), guide.type(open.type).label, linkOf(open),
                    onEditLine = { e -> app.photos.photographer = e.photographer
                        app.photos.editLine(open.id, e.caption, e.photographer, e.bearing, e.context, e.shot, e.shotType) },
                    onAnswer = { k, v -> app.photos.answer(open.id, k, v) },
                    onRetake = {
                        // Same register line as the original; the new shot is linked when it is saved.
                        retakeOf = open.id; context = open.context; shotType = open.shotType; typeId = open.type
                        openId = null; tab = Tab.CAPTURE
                    },
                    onKeep = { app.photos.decide(open.id, Decision.KEPT); openId = null },
                    onRecheck = { app.photos.recheck(open.id) },
                    onVoid = { reason, del -> app.photos.voidShot(open.id, reason, del) },
                    onUnvoid = { app.photos.unvoid(open.id) },
                    onClose = { openId = null })
            }
        }
        return
    }
    if (openId != null) { CenteredBox { CircularProgressIndicator() }; return } // record is being added
    if (beforeMovingOn) {
        BackHandler { beforeMovingOn = false }
        Scaffold(containerColor = com.lrlr.digphotocheck.ui.Field.Graphite, contentColor = MaterialTheme.colorScheme.onBackground) { pad -> Box(Modifier.padding(pad).background(MaterialTheme.colorScheme.background)) {
            com.lrlr.digphotocheck.ui.BeforeMovingOnScreen(records.filter { it.site == guide.site }, context,
                onOpen = { openId = it.id }, onClose = { beforeMovingOn = false })
        } }
        return
    }

    val siteRecords = records.filter { it.site == guide.site }
    val lastShot = siteRecords.maxByOrNull { it.createdAt }
    // Camera tab is a dark instrument screen (light status-bar icons); the rest is paper.
    val activity = ctx as ComponentActivity
    androidx.compose.runtime.LaunchedEffect(tab) {
        val dark = tab == Tab.CAPTURE
        activity.enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
    }
    // Landscape: tabs move to a side rail so the viewfinder keeps the full height.
    val landscapeNav = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val navIcon: @Composable (Tab) -> Unit = { t ->
        when (t) {
            Tab.CAPTURE -> Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_tab_camera), null)
            Tab.TODAY -> Icon(Icons.AutoMirrored.Filled.List, null)
            Tab.GUIDE -> Icon(Icons.Filled.Settings, null)
        }
    }
    val muted = androidx.compose.ui.graphics.Color(0xFFB9C0C8)
    Row(Modifier.fillMaxSize().background(com.lrlr.digphotocheck.ui.Field.Graphite)) {
    if (landscapeNav) androidx.compose.material3.NavigationRail(containerColor = com.lrlr.digphotocheck.ui.Field.Graphite,
        modifier = Modifier.fillMaxHeight().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing.only(
            androidx.compose.foundation.layout.WindowInsetsSides.Start + androidx.compose.foundation.layout.WindowInsetsSides.Vertical))) {
        Tab.entries.forEach { t ->
            androidx.compose.material3.NavigationRailItem(selected = tab == t, onClick = { tab = t }, label = { Text(t.label) }, icon = { navIcon(t) },
                colors = androidx.compose.material3.NavigationRailItemDefaults.colors(
                    selectedIconColor = androidx.compose.ui.graphics.Color.White, selectedTextColor = com.lrlr.digphotocheck.ui.Field.Orange,
                    indicatorColor = com.lrlr.digphotocheck.ui.Field.Orange, unselectedIconColor = muted, unselectedTextColor = muted))
        }
    }
    Scaffold(modifier = Modifier.weight(1f), containerColor = if (tab == Tab.CAPTURE) androidx.compose.ui.graphics.Color.Black else com.lrlr.digphotocheck.ui.Field.Graphite,
        contentColor = if (tab == Tab.CAPTURE) androidx.compose.ui.graphics.Color.White else MaterialTheme.colorScheme.onBackground, bottomBar = {
        if (!landscapeNav) NavigationBar(containerColor = com.lrlr.digphotocheck.ui.Field.Graphite, tonalElevation = 0.dp) {
            Tab.entries.forEach { t ->
                NavigationBarItem(selected = tab == t, onClick = { tab = t }, label = { Text(t.label) },
                    colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                        selectedIconColor = androidx.compose.ui.graphics.Color.White, selectedTextColor = com.lrlr.digphotocheck.ui.Field.Orange,
                        indicatorColor = com.lrlr.digphotocheck.ui.Field.Orange, unselectedIconColor = muted, unselectedTextColor = muted),
                    icon = { navIcon(t) })
            }
        }
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize().background(if (tab == Tab.CAPTURE) androidx.compose.ui.graphics.Color.Black else MaterialTheme.colorScheme.background)) {
            when (tab) {
                Tab.CAPTURE -> if (!camGranted) CenteredBox {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Filled.Info, null)
                        Text("Camera access is needed to take record photos. Photos stay on this phone.")
                        Button({ askCam.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
                    }
                } else CaptureScreen(
                    guide = guide, cloudAllowed = cloud == true, typeId = typeId, onType = { typeId = it },
                    context = context, shot = shot, shotUsed = { n -> siteRecords.any { it.shot == n && it.shotPrefix == prefix } }, shotPrefix = prefix,
                    onRegisterLine = { c, n -> context = c; app.photos.lastContext = c; shotOverride = n.takeIf { it != app.photos.nextShot(guide.site, records, prefix) } },
                    shotType = shotType, onShotType = { shotType = it; app.photos.lastShotType = it },
                    last = lastShot, lastFile = lastShot?.let { app.photos.file(it) },
                    newFile = { app.photos.newPhotoFile(guide.site, context, shot, prefix) },
                    onSaved = { f, h ->
                        // Stay on the camera: checks run in the background; the last-photo thumb and a warning strip report them.
                        app.photos.onSaved(f, PhotoRepository.CaptureMeta(typeId, guide.site, cloud == true, context, shot, shotType, h.deg, retakeOf, prefix,
                            bearingTrue = h.trueNorth, bearingReliable = h.reliable))
                        shotOverride = null; retakeOf = ""
                    },
                    onOpen = { openId = it.id },
                    onCloudChip = { tab = Tab.GUIDE },
                    heading = heading,
                )
                Tab.TODAY -> RegisterScreen(guide.site, siteRecords, app.photos.duplicateShots(guide.site, records), { app.photos.file(it) },
                    { guide.type(it).label }, { openId = it.id }, linkOf = { linkOf(it) }, onBeforeMovingOn = { beforeMovingOn = true },
                    onImport = { importCamera.launch(arrayOf("image/jpeg")) }, importMsg = importMsg,
                    onExport = { app.photos.startExport(guide.site, guide.toJson().toString(1)) { guide.type(it).label } })
                Tab.GUIDE -> GuideScreen(guide, cloud == true, { app.consent.set(guide.site, it) },
                    onUseGenerated = { id, text, s -> app.guides.updateType(id, text, s, "Edited: cloud-generated text for one type (${Ai.CLOUD_MODEL})") },
                    onReset = { app.guides.resetToSample() },
                    onImport = { json -> app.guides.import(json) },
                    onSitePosition = { a, b -> app.guides.setSitePosition(a, b) })
            }
        }
    }
    }
}

private fun ShotTypesLabel(id: String) = com.lrlr.digphotocheck.data.ShotTypes.of(id).label
