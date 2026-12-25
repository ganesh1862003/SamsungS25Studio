package com.s25studio.camera.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.s25studio.core.model.MotionReadout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Gyroscope + gravity: camera-shake magnitude, tripod detection, level (roll/pitch) and integrated
 * yaw for guided panorama capture.
 */
class MotionSensor(context: Context) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravity = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    val hasGyroscope: Boolean get() = gyro != null

    private val _motion = MutableStateFlow(MotionReadout(0f, false, 0f, 0f))
    val motion: StateFlow<MotionReadout> = _motion

    /** Integrated rotation about the device's vertical axis (radians) since [resetYaw]. */
    @Volatile var yawRad: Float = 0f; private set

    private var smoothed = 0f
    private var stillSince = 0L
    private var lastGyroTs = 0L
    private var roll = 0f
    private var pitch = 0f
    /** Display rotation in degrees (0/90/180/270), set by the UI. */
    @Volatile var displayRotation: Int = 0

    fun start() {
        gyro?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        gravity?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() = sm.unregisterListener(this)

    fun resetYaw() { yawRad = 0f }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                val mag = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
                smoothed = smoothed * 0.85f + mag * 0.15f
                val now = System.currentTimeMillis()
                // A steady hand reads about 0.01-0.03 rad/s; a phone on a support stays well under 0.006.
                if (smoothed < 0.006f) { if (stillSince == 0L) stillSince = now } else stillSince = 0L
                if (lastGyroTs != 0L) {
                    val dt = (e.timestamp - lastGyroTs) / 1e9f
                    // Panning axis: device Y in portrait, device X in landscape.
                    val axis = if (displayRotation % 180 == 0) e.values[1] else e.values[0]
                    if (dt in 0f..0.1f) yawRad += axis * dt
                }
                lastGyroTs = e.timestamp
                publish()
            }
            Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER -> {
                val gx = e.values[0]; val gy = e.values[1]; val gz = e.values[2]
                val r = Math.toDegrees(atan2(gx.toDouble(), gy.toDouble())).toFloat()
                roll = when (displayRotation) { 90 -> r - 90f; 270 -> r + 90f; 180 -> r + 180f; else -> r }.let { normalize(it) }
                pitch = Math.toDegrees(atan2(gz.toDouble(), sqrt((gx * gx + gy * gy).toDouble()))).toFloat()
                publish()
            }
        }
    }

    private fun normalize(d: Float): Float { var x = d; while (x > 180f) x -= 360f; while (x < -180f) x += 360f; return x }

    private fun publish() {
        val tripod = stillSince != 0L && System.currentTimeMillis() - stillSince > 2500
        _motion.value = MotionReadout(smoothed, tripod, roll, pitch)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
