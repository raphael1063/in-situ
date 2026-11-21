package com.lrlr.digphotocheck.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.lrlr.digphotocheck.data.Decision
import com.lrlr.digphotocheck.data.PhotoRecord
import com.lrlr.digphotocheck.data.RecordState
import com.lrlr.digphotocheck.data.ShotTypes
import com.lrlr.digphotocheck.data.shotLabel

/** One thing to sort out before the context is changed for good. */
data class OpenItem(val title: String, val detail: String, val record: PhotoRecord? = null, val blocking: Boolean = true)

/**
 * "Before moving on" check: what still needs a look in one context while the scene is still there — before finds are
 * lifted or the next layer is dug (the end-of-session reconciliation field manuals ask for: missing numbers,
 * duplicates, wrong context references, unreviewed shots).
 */
fun openItems(context: String, siteRecords: List<PhotoRecord>): List<OpenItem> {
    val inCtx = siteRecords.filter { it.context == context }
    val out = mutableListOf<OpenItem>()
    inCtx.filter { it.state == RecordState.CHECKING }.forEach { out += OpenItem("${it.shotLabel} still checking", "Wait a moment before moving on.", it) }
    inCtx.filter { it.needsReview }.sortedBy { it.shot }.forEach { r ->
        // Same priority as the result screen's next action (board mismatch first, light last).
        val action = nextAction(r)
        out += OpenItem("${r.shotLabel} · ${ShotTypes.of(r.shotType).short}: ${action?.substringBefore(". ")?.removeSuffix(".") ?: "needs a look"}",
            "Open it, then retake or mark reviewed.", r)
    }
    // Numbering, per prefix sequence: gaps and duplicates within the range this context used.
    inCtx.filter { it.shot > 0 }.groupBy { it.shotPrefix }.forEach { (prefix, rows) ->
        val all = siteRecords.filter { it.shotPrefix == prefix && it.shot > 0 }
        val used = all.map { it.shot }.toSet()
        val lo = rows.minOf { it.shot }; val hi = rows.maxOf { it.shot }
        val gaps = (lo..hi).filter { it !in used }
        if (gaps.isNotEmpty()) out += OpenItem("Missing shot numbers: ${gaps.take(6).joinToString { "#" + shotLabel(prefix, it) }}" + if (gaps.size > 6) "…" else "",
            "Numbers skipped in the register. If a photo was taken on another camera, note it; otherwise correct the next shot number.", blocking = false)
        all.groupBy { it.shot }.filterValues { it.size > 1 }.keys.filter { it in lo..hi }.forEach { n ->
            out += OpenItem("Shot #${shotLabel(prefix, n)} used twice", "Two photos share this number. Renumber one in the register before handing over.")
        }
    }
    // Context coverage: start / during / end shots are the usual set for a context.
    if (inCtx.isNotEmpty()) {
        val have = inCtx.filter { it.decision != Decision.RETAKE && it.decision != Decision.VOID }.map { it.shotType }.toSet()
        val missing = listOf("pre" to "pre-ex", "mid" to "mid-ex", "post" to "post-ex").filter { it.first !in have }.map { it.second }
        if (missing.isNotEmpty()) out += OpenItem("No ${missing.joinToString(" / ")} shot for this context",
            "Usual set is a shot at the start, during and end of each context. Skip if your project doesn't need it.", blocking = false)
    }
    return out
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BeforeMovingOnScreen(siteRecords: List<PhotoRecord>, currentContext: String, onOpen: (PhotoRecord) -> Unit, onClose: () -> Unit) {
    val contexts = siteRecords.map { it.context }.filter { it.isNotBlank() }.distinct().sorted()
    var ctx by rememberSaveable { mutableStateOf(currentContext.ifBlank { contexts.lastOrNull().orEmpty() }) }
    val items = openItems(ctx, siteRecords)
    val blocking = items.count { it.blocking }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).wrapContentWidth().widthIn(max = 840.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text("Before moving on", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            TextButton(onClose) { Text("Close") }
        }
        Text("Check a context before finds are lifted or the next layer is dug, while you can still retake.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            contexts.forEach { c -> FilterChip(c == ctx, { ctx = c }, { Text(c) }) }
        }
        val n = siteRecords.count { it.context == ctx }
        Surface(color = if (blocking == 0) Field.OkBg else Field.WarnBg, shape = RoundedCornerShape(4.dp)) {
            Text(
                if (n == 0) "No photos in context ${ctx.ifBlank { "—" }} yet."
                else if (blocking == 0) "Context $ctx: $n photos, nothing left to fix." + if (items.isNotEmpty()) " ${items.size} note(s) below." else ""
                else "Context $ctx: $blocking thing(s) to sort out before moving on.",
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(12.dp))
        }
        items.forEach { it ->
            Column(Modifier.fillMaxWidth().then(if (it.record != null) Modifier.clickable(role = Role.Button) { onOpen(it.record) } else Modifier).padding(vertical = 6.dp)) {
                Text((if (it.blocking) "• " else "○ ") + it.title, style = MaterialTheme.typography.titleSmall)
                Text(it.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
