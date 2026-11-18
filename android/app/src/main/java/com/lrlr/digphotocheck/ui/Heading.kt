package com.lrlr.digphotocheck.ui

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * Photo direction for the register, from the rotation-vector sensor (offline, no location needed).
 * Upright shots: the direction the back camera faces. Overhead shots (camera pointing down, common for plans and
 * finds in situ): the direction the top of the phone points, which is what the photo's "up" shows.
 * Value: degrees from magnetic north, or -1 when the phone has no such sensor.
 */
@Composable
fun rememberHeading(): State<Int> {
    val ctx = LocalContext.current
    val heading = remember { mutableIntStateOf(-1) }
    DisposableEffect(Unit) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val r = FloatArray(9)
        var smooth = Double.NaN
        var skip = 3 // the first rotation-vector events after registering can be an identity/zero reading
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                if (skip > 0) { skip--; return }
                SensorManager.getRotationMatrixFromVector(r, e.values)
                // World (east, north, up) components of the camera's view direction (device -Z) and the device's top (+Y).
                val camE = -r[2]; val camN = -r[5]; val camU = -r[8]
                val rad = if (camU < -0.75f) atan2(r[1].toDouble(), r[4].toDouble()) // looking down → top of phone
                          else atan2(camE.toDouble(), camN.toDouble())
                // Light smoothing on the unit circle so the number doesn't flicker.
                smooth = if (smooth.isNaN()) rad else {
                    val d = atan2(kotlin.math.sin(rad - smooth), kotlin.math.cos(rad - smooth))
                    smooth + 0.2 * d
                }
                heading.intValue = ((Math.toDegrees(smooth) + 360.0) % 360.0).roundToInt() % 360
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        if (sensor != null) sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }
    return heading
}
