package com.annie.appianway.platform

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.location.Location
import android.view.Display
import android.view.Surface
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlin.math.abs
import kotlin.math.atan2

// Android's "rotation vector" finds magnetic north
internal class AndroidCompass(private val context: Context) {

    private val sensors: SensorManager? by lazy { context.getSystemService(SensorManager::class.java) }
    private val displays: DisplayManager? by lazy { context.getSystemService(DisplayManager::class.java) }

    private var declination = 0f
    private var declinationLat = Double.NaN
    private var declinationLon = Double.NaN

    fun isAt(fix: Location) {
        if (abs(fix.latitude - declinationLat) < SAME_PLACE_DEGREES && abs(fix.longitude - declinationLon) < SAME_PLACE_DEGREES) return
        declination = GeomagneticField(
            fix.latitude.toFloat(),
            fix.longitude.toFloat(),
            if (fix.hasAltitude()) fix.altitude.toFloat() else 0f,
            System.currentTimeMillis(),
        ).declination
        declinationLat = fix.latitude
        declinationLon = fix.longitude
    }

    fun headings(): Flow<Float?> = callbackFlow {
        val sensors = sensors
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (sensors == null || sensor == null) {
            close()
            return@callbackFlow
        }
        val listener = object : SensorEventListener {
            private val rotation = FloatArray(9)
            private val steady = SteadyHeading()
            private var told = false

            override fun onSensorChanged(event: SensorEvent) {
                val magnetic = if (event.accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE) {
                    null
                } else {
                    SensorManager.getRotationMatrixFromVector(rotation, event.values)
                    headingOf(rotation, displayRotation())
                }
                if (magnetic == null) {
                    if (told) trySend(null)
                    told = false
                    steady.reset()
                    return
                }
                val heading = steady.take(magnetic + declination) ?: return
                told = true
                trySend(heading)
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit 
        }
        if (!sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)) {
            close()
            return@callbackFlow
        }
        awaitClose { sensors.unregisterListener(listener) }
    }.conflate()

    private fun displayRotation(): Int = displays?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0

    private companion object {
        const val SAME_PLACE_DEGREES = 0.1
    }
}

// which way location marker should face
internal fun headingOf(rotation: FloatArray, displayRotation: Int): Float? {
    val x: Float
    val y: Float
    when (displayRotation) {
        Surface.ROTATION_90 -> { x = 1f; y = 0f }
        Surface.ROTATION_180 -> { x = 0f; y = -1f }
        Surface.ROTATION_270 -> { x = -1f; y = 0f }
        else -> { x = 0f; y = 1f }
    }
    var east = rotation[0] * x + rotation[1] * y
    var north = rotation[3] * x + rotation[4] * y
    val up = rotation[6] * x + rotation[7] * y
    if (up > 0f) {
        east -= up * rotation[2]
        north -= up * rotation[5]
    }
    if (!(east * east + north * north >= LEAST_LENGTH * LEAST_LENGTH)) return null
    return normalizedHeading(Math.toDegrees(atan2(east, north).toDouble()).toFloat())
}

private const val LEAST_LENGTH = 0.15f

internal fun normalizedHeading(degrees: Float): Float {
    val turned = degrees % 360f
    val positive = if (turned < 0f) turned + 360f else turned
    return if (positive >= 360f) 0f else positive
}

internal fun turnBetween(from: Float, to: Float): Float {
    val turn = (to - from) % 360f
    return when {
        turn > 180f -> turn - 360f
        turn < -180f -> turn + 360f
        else -> turn
    }
}

// make compass appear steady
internal class SteadyHeading(private val share: Float = 0.35f, private val leastTurn: Float = 1f) {
    private var steady = Float.NaN
    private var passedOn = Float.NaN

    fun take(reading: Float): Float? {
        steady = if (steady.isNaN()) normalizedHeading(reading) else normalizedHeading(steady + turnBetween(steady, reading) * share)
        if (!passedOn.isNaN() && abs(turnBetween(passedOn, steady)) < leastTurn) return null
        passedOn = steady
        return steady
    }

    fun reset() {
        steady = Float.NaN
        passedOn = Float.NaN
    }
}
