package ru.nsu.vrmp.shaman.sensors

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.core.content.ContextCompat
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

internal class AndroidGameSensors(private val context: Context) {
    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val proximitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY)

    val hasProximitySensor: Boolean get() = proximitySensor != null

    fun subscribe(
        onProximityChanged: (Boolean, Long) -> Unit,
        onChargerConnected: () -> Unit,
    ): Closeable {
        val chargerReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_POWER_CONNECTED) onChargerConnected()
            }
        }
        ContextCompat.registerReceiver(
            context,
            chargerReceiver,
            IntentFilter(Intent.ACTION_POWER_CONNECTED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        val proximityListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val distanceCm = event.values[0]
                if (distanceCm.isFinite() && distanceCm >= 0f) {
                    val nearLimitCm = minOf(event.sensor.maximumRange, 5f)
                    onProximityChanged(distanceCm < nearLimitCm, event.timestamp)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        proximitySensor?.let {
            sensorManager?.registerListener(proximityListener, it, SensorManager.SENSOR_DELAY_GAME)
        }

        val closed = AtomicBoolean(false)
        return Closeable {
            if (!closed.compareAndSet(false, true)) return@Closeable
            sensorManager?.unregisterListener(proximityListener)
            runCatching { context.unregisterReceiver(chargerReceiver) }
        }
    }
}
