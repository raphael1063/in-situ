package com.lrlr.digphotocheck.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.lrlr.digphotocheck.data.CheckStatus
import com.lrlr.digphotocheck.data.Decision
import com.lrlr.digphotocheck.data.PhotoRecord
import com.lrlr.digphotocheck.data.RecordState
import java.io.File
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SessionScreen(today: List<PhotoRecord>, fileOf: (PhotoRecord) -> File, labelOf: (String) -> String, onOpen: (PhotoRecord) -> Unit) {
    var reviewOnly by rememberSaveable { mutableStateOf(false) }
    val shown = if (reviewOnly) today.filter { it.needsReview } else today
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text("Today", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 12.dp))
        val review = today.count { it.needsReview }; val checking = today.count { it.state == RecordState.CHECKING }
        Text("${today.size} photos · $review need review" + if (checking > 0) " · $checking checking" else "",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!reviewOnly, { reviewOnly = false }, { Text("All") })
            FilterChip(reviewOnly, { reviewOnly = true }, { Text("Needs review ($review)") })
        }
        if (shown.isEmpty()) Text(if (reviewOnly) "Nothing needs review." else "No photos yet today.", modifier = Modifier.padding(top = 24.dp))
        LazyColumn {
            items(shown, key = { it.id }) { r ->
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(r) }.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val bmp = rememberPhoto(fileOf(r), 200)
                    Box(Modifier.size(72.dp).clip(RoundedCornerShape(8.dp))) {
                        bmp?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val status = when {
                            r.state == RecordState.CHECKING -> "Checking…"
                            r.notCheckedOnDevice -> "Not checked on device — saved"
                            r.needsReview -> "Needs review"
                            else -> "Looks good"
                        }
                        Text("${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(r.createdAt))} · ${labelOf(r.type)}", style = MaterialTheme.typography.titleSmall)
                        Text(status + when (r.decision) { Decision.KEPT -> " · kept"; Decision.RETAKE -> " · retake requested"; else -> "" },
                            style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            r.checks.filter { it.status == CheckStatus.WARN || it.status == CheckStatus.UNKNOWN }.forEach { StatusChip(it.text, it.status) }
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
