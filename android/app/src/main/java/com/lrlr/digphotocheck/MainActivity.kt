package com.lrlr.digphotocheck

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.ondevice.DownloadStatus
import com.google.firebase.ai.ondevice.FirebaseAIOnDevice
import com.google.firebase.ai.ondevice.OnDeviceModelStatus
import com.google.firebase.ai.type.PublicPreviewAPI
import kotlinx.coroutines.launch

/** Day-1 shell: shows on-device model readiness. The capture/check flow comes next. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { StatusScreen() } } }
    }
}

@OptIn(PublicPreviewAPI::class)
@Composable
private fun StatusScreen() {
    var status by remember { mutableStateOf("checking…") }
    var modelName by remember { mutableStateOf("") }
    var download by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        status = runCatching { statusName(FirebaseAIOnDevice.checkStatus()) }.getOrElse { "error: ${it.message}" }
        modelName = runCatching { Ai.model(InferenceMode.ONLY_ON_DEVICE).onDeviceExtension?.getModelName() ?: "" }
            .getOrElse { "error: ${it.message}" }
    }
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Dig Photo Check", style = MaterialTheme.typography.headlineMedium)
        Text("On-device model: $status")
        if (modelName.isNotEmpty()) Text("Model: $modelName")
        Text("Cloud model: ${Ai.CLOUD_MODEL}")
        if (status == "DOWNLOADABLE") {
            Button(onClick = {
                scope.launch {
                    FirebaseAIOnDevice.download().collect { ds ->
                        download = when (ds) {
                            is DownloadStatus.DownloadStarted -> "started (${ds.bytesToDownload} bytes)"
                            is DownloadStatus.DownloadInProgress -> "${ds.totalBytesDownloaded} bytes"
                            is DownloadStatus.DownloadFailed -> "failed: $ds"
                            else -> "done"
                        }
                    }
                    status = statusName(FirebaseAIOnDevice.checkStatus())
                }
            }) { Text("Download on-device model") }
        }
        if (download.isNotEmpty()) Text("Download: $download")
    }
}

private fun statusName(s: OnDeviceModelStatus) = when (s) {
    OnDeviceModelStatus.AVAILABLE -> "AVAILABLE"
    OnDeviceModelStatus.DOWNLOADABLE -> "DOWNLOADABLE"
    OnDeviceModelStatus.DOWNLOADING -> "DOWNLOADING"
    OnDeviceModelStatus.UNAVAILABLE -> "UNAVAILABLE"
    else -> s.toString()
}
