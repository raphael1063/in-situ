package com.lrlr.digphotocheck

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Debug-only: set the capture screen's register line from adb (screen-rig tests), as if typed by the recorder.
 *   am broadcast -n com.lrlr.digphotocheck/.DebugLineReceiver --es context T3-1012 --es shotType mid --es type pottery
 */
class DebugLineReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext as DigApp
        app.photos.debugLine.value = Triple(intent.getStringExtra("context") ?: "", intent.getStringExtra("shotType") ?: "", intent.getStringExtra("type") ?: "")
    }
}
