package dev.elevate.sensors

import android.content.Context
import android.hardware.*
import android.hardware.Sensor.*
import android.os.SystemClock
import dev.elevate.*

data class SensorInfo(
    val name: String, val vendor: String?, val resolution: Float?, val status: Int? = null,
    val hz: Double? = null, val values: List<Float> = emptyList(), val sd: Double? = null
)

class DeviceSensors(context: Context, private val receive: (Raw) -> Unit) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val names = linkedMapOf(
        TYPE_PRESSURE to "Pressure", TYPE_ACCELEROMETER to "Accelerometer",
        TYPE_ROTATION_VECTOR to "Rotation", TYPE_GAME_ROTATION_VECTOR to "Game rotation",
        TYPE_GYROSCOPE to "Gyroscope", TYPE_GRAVITY to "Gravity",
        TYPE_LINEAR_ACCELERATION to "Linear acceleration", TYPE_MAGNETIC_FIELD to "Magnetic field",
        TYPE_PROXIMITY to "Proximity", TYPE_AMBIENT_TEMPERATURE to "Air temperature",
        TYPE_RELATIVE_HUMIDITY to "Humidity", TYPE_STEP_DETECTOR to "Step",
        TYPE_STEP_COUNTER to "Steps"
    )
    private val inventory = names.mapValues { manager.getDefaultSensor(it.key) }
    val hasPressure = inventory[TYPE_PRESSURE] != null
    val available = names.filterKeys { inventory[it] != null }.values.joinToString()
    val proximityLimit get() = inventory[TYPE_PROXIMITY]?.maximumRange?.toDouble()
    private val readings = mutableMapOf<Int, ArrayDeque<Raw>>()
    private val statuses = mutableMapOf<Int, Int>()
    fun report() = names.map { (type, name) ->
        val sensor = inventory[type]
        val rows = readings[type]
        val dt = rows?.takeIf { it.size > 1 }?.let { it.last().ns.since(it.first().ns) }
        SensorInfo(name, sensor?.let { "${it.vendor} · ${it.name}" }, sensor?.resolution,
            statuses[type], if (dt != null && dt > 0 && SystemClock.elapsedRealtimeNanos().since(rows.last().ns) < 3)
                (rows.size - 1) / dt else null,
            rows?.lastOrNull()?.values.orEmpty(), rows?.map { it.values.first().toDouble() }?.sd())
    }
    fun start(settings: Settings, slow: Boolean, steps: Boolean) {
        stop()
        val motionHz = when {
            slow -> 10
            !hasPressure && settings.mode != Mode.TRACK -> minOf(20,settings.profile.hz)
            else -> settings.profile.hz
        }
        for ((type, sensor) in inventory) {
            if (sensor == null || (!steps && type in listOf(TYPE_STEP_COUNTER, TYPE_STEP_DETECTOR))) continue
            if (type == TYPE_GAME_ROTATION_VECTOR && inventory[TYPE_ROTATION_VECTOR] != null) continue
            val delayUs = when (type) {
                TYPE_PRESSURE -> maxOf(settings.pressureMs, if (slow) 500 else 0) * 1000
                TYPE_AMBIENT_TEMPERATURE, TYPE_RELATIVE_HUMIDITY, TYPE_PROXIMITY -> 1_000_000
                TYPE_MAGNETIC_FIELD -> 100_000
                else -> 1_000_000 / motionHz
            }
            if (!runCatching { manager.registerListener(this, sensor, delayUs) }.getOrDefault(false)) statuses[type] = -1
        }
    }
    fun stop() {
        manager.unregisterListener(this)
        readings.clear()
        statuses.clear()
    }
    override fun onSensorChanged(event: SensorEvent) {
        val type = event.sensor.type
        if (event.values.isEmpty() || event.values.any { !it.isFinite() }) return
        val sample = Raw(event.timestamp, names.getValue(type), event.values.toList(), event.accuracy)
        val q = readings.getOrPut(type) { ArrayDeque() }
        q.addLast(sample)
        if (q.size > 60) q.removeFirst()
        statuses[type] = event.accuracy
        receive(sample)
    }
    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) { statuses[sensor.type] = accuracy }
}
