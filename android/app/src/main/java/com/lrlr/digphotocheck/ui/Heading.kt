package com.lrlr.digphotocheck.ui

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Photo direction for the register, from the rotation-vector sensor (offline).
 * Upright shots: the direction the back camera faces. Overhead shots (camera pointing down, common for plans and
 * finds in situ): the direction the top of the phone points, which is what the photo's "up" shows.
 *
 * Calibration:
 *  - The magnetometer's accuracy is watched; LOW/UNRELIABLE means "move the phone in a figure 8" and the shot's
 *    bearing is stored as not reliable.
 *  - With the site's latitude/longitude (project settings) the magnetic declination is computed offline
 *    (android.hardware.GeomagneticField, World Magnetic Model) and bearings are given from true north.
 *  - The bearing written at the shutter is the circular mean of the last second, not one jittery sample.
 */
data class Heading(
    val deg: Int,          // 0..359, or -1 when the phone has no such sensor (yet)
    val reliable: Boolean, // magnetometer accuracy MEDIUM or HIGH
    val trueNorth: Boolean,
    val declination: Float,
) {
    val label: String get() = if (deg < 0) "—" else "%03d°%s".format(deg, if (trueNorth) "T" else "M")
}

class HeadingTracker(private val declination: Float?) {
    private val samples = ArrayDeque<Pair<Long, Double>>() // (elapsedMs, radians)
    var accuracy = SensorManager.SENSOR_STATUS_UNRELIABLE

    fun add(rad: Double) {
        val now = SystemClock.elapsedRealtime()
        samples.addLast(now to rad)
        while (samples.isNotEmpty() && now - samples.first().first > 1_000) samples.removeFirst()
    }

    /** Circular mean of the last second, corrected to true north when the site position is known. */
    fun current(): Heading {
        if (samples.isEmpty()) return Heading(-1, false, declination != null, declination ?: 0f)
        val s = samples.sumOf { sin(it.second) }; val c = samples.sumOf { cos(it.second) }
        var d = Math.toDegrees(atan2(s, c)) + (declination ?: 0f)
        d = ((d % 360) + 360) % 360
        return Heading(d.roundToInt() % 360, accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM, declination != null, declination ?: 0f)
    }
}

/** Declination at the site (degrees east of true north), from the offline World Magnetic Model. */
fun declinationAt(lat: Double?, lon: Double?): Float? =
    if (lat == null || lon == null) null else GeomagneticField(lat.toFloat(), lon.toFloat(), 0f, System.currentTimeMillis()).declination

@Composable
fun rememberHeading(siteLat: Double? = null, siteLon: Double? = null): State<Heading> {
    val ctx = LocalContext.current
    val decl = remember(siteLat, siteLon) { declinationAt(siteLat, siteLon) }
    val state = remember { mutableStateOf(Heading(-1, false, decl != null, decl ?: 0f)) }
    DisposableEffect(decl) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        val tracker = HeadingTracker(decl)
        val r = FloatArray(9)
        var skip = 3 // the first rotation-vector events after registering can be an identity/zero reading
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                if (e.sensor.type == Sensor.TYPE_MAGNETIC_FIELD) { tracker.accuracy = e.accuracy; return }
                if (skip > 0) { skip--; return }
                SensorManager.getRotationMatrixFromVector(r, e.values)
                // World (east, north, up) components of the camera's view direction (device -Z) and the device's top (+Y).
                val camE = -r[2]; val camN = -r[5]; val camU = -r[8]
                val rad = if (camU < -0.75f) atan2(r[1].toDouble(), r[4].toDouble()) // looking down → top of phone
                          else atan2(camE.toDouble(), camN.toDouble())
                tracker.add(rad)
                state.value = tracker.current()
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {
                if (s?.type == Sensor.TYPE_MAGNETIC_FIELD) { tracker.accuracy = a; state.value = tracker.current() }
            }
        }
        if (rot != null) sm.registerListener(listener, rot, SensorManager.SENSOR_DELAY_UI)
        if (mag != null) sm.registerListener(listener, mag, SensorManager.SENSOR_DELAY_NORMAL)
        onDispose { sm.unregisterListener(listener) }
    }
    return state
}
