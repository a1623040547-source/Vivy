package app.vivy.android

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Read-only diagnostics. No permission dialogs, media capture or device discovery. */
internal object AndroidDevices {
    private data class Measure(val type: Int, val unit: String, val axes: Int = 1)
    private val measures = mapOf(
        "light" to Measure(Sensor.TYPE_LIGHT, "lx"),
        "accelerometer" to Measure(Sensor.TYPE_ACCELEROMETER, "m/s²", 3),
        "gyroscope" to Measure(Sensor.TYPE_GYROSCOPE, "rad/s", 3),
        "pressure" to Measure(Sensor.TYPE_PRESSURE, "hPa"),
        "proximity" to Measure(Sensor.TYPE_PROXIMITY, "cm")
    )

    private fun result(status: String, reason: String? = null) =
        JSONObject().put("status", status).put("reason", reason)

    internal fun permission(name: String, declared: Boolean, granted: Boolean): JSONObject {
        val state = when {
            !declared -> result("unsupported", "permission_not_declared")
            !granted -> result("permission_required")
            else -> result("available")
        }
        return state.put("permission", name).put("declared", declared)
    }

    private fun access(context: Context, suffix: String): JSONObject {
        val name = "android.permission.$suffix"
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        return permission(name, info.requestedPermissions?.contains(name) == true,
            context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED)
    }

    fun call(context: Context, name: String, args: JSONObject): JSONObject? = try {
        when (name) {
            "android.sensors.list", "android.sensors.read" -> sensors(context, name, args)
            "android.calendar.status" -> access(context, "READ_CALENDAR").put("scope", "read_permission")
            "android.health.status" -> when {
                Build.VERSION.SDK_INT < 34 -> result("unsupported", "native_health_connect_requires_api_34")
                context.getSystemService(Context.HEALTHCONNECT_SERVICE) == null -> result("unavailable", "health_connect")
                else -> access(context, "health.READ_STEPS").put("scope", "steps_permission")
            }
            "android.bluetooth.status" -> bluetooth(context)
            "android.media.status" -> result("available").put("scope", "user_picker")
                .put("requiresUserAction", true).put("operations", JSONArray())
                .put("userActions", JSONArray().put("attachment.pick").put("attachment.file"))
            "android.camera.status" -> {
                val hardware = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
                val state = if (hardware) result("available") else result("unavailable", "no_camera_hardware")
                state.put("scope", "composer_action").put("hardware", hardware)
                    .put("requiresUserAction", true).put("handlerVerified", false)
                    .put("operations", JSONArray())
                    .put("userActions", if (hardware) JSONArray().put("attachment.camera") else JSONArray())
            }
            else -> null
        }
    } catch (_: SecurityException) {
        result("error", "platform_access_denied")
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        result("error", "interrupted")
    } catch (_: Exception) {
        result("error", "device_service_failure")
    }

    private fun bluetooth(context: Context): JSONObject {
        val manager = context.getSystemService(BluetoothManager::class.java)
            ?: return result("unavailable", "bluetooth_service")
        val adapter = manager.adapter ?: return result("unavailable", "no_adapter")
        val modern = Build.VERSION.SDK_INT >= 31
        val permission = access(context, if (modern) "BLUETOOTH_CONNECT" else "BLUETOOTH")
        return adapterStatus(modern, permission) { adapter.state }
    }

    // Android 12+ lets modern targets read adapter power independently of CONNECT.
    internal fun adapterStatus(modern: Boolean, permission: JSONObject, read: () -> Int): JSONObject {
        val access = permission.getString("status")
        if (!modern && access != "available") return permission
        val state = when (read()) {
            BluetoothAdapter.STATE_ON -> "on"
            BluetoothAdapter.STATE_OFF -> "off"
            BluetoothAdapter.STATE_TURNING_ON -> "turning_on"
            BluetoothAdapter.STATE_TURNING_OFF -> "turning_off"
            else -> return result("unavailable", "unknown_adapter_state")
        }
        return result("available").put("scope", "adapter_state").put("state", state)
            .put("enabled", state == "on")
            .put("permission", permission.getString("permission"))
            .put("declared", permission.getBoolean("declared"))
            .put("permissionStatus", access)
    }

    private fun sensors(context: Context, name: String, args: JSONObject): JSONObject {
        val manager = context.getSystemService(SensorManager::class.java)
            ?: return result("unavailable", "sensor_service")
        if (name == "android.sensors.list") {
            val list = JSONArray()
            measures.forEach { (key, measure) ->
                if (manager.getDefaultSensor(measure.type) != null)
                    list.put(JSONObject().put("sensor", key).put("unit", measure.unit).put("axes", measure.axes))
            }
            return result(if (list.length() == 0) "unavailable" else "available").put("sensors", list)
        }
        val key = args.optString("sensor")
        val measure = measures[key] ?: return result("unsupported", "unknown_sensor")
        val sensor = manager.getDefaultSensor(measure.type) ?: return result("unavailable", "no_sensor")
        if (Looper.myLooper() == Looper.getMainLooper()) return result("error", "worker_required")
        val samples = ArrayBlockingQueue<FloatArray>(1)
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
            override fun onSensorChanged(event: SensorEvent) {
                samples.offer(event.values.clone())
            }
        }
        return sample(key, samples, 2000, {
            manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL, Handler(Looper.getMainLooper()))
        }, { manager.unregisterListener(listener) })
    }

    internal fun sample(key: String, samples: ArrayBlockingQueue<FloatArray>, timeoutMs: Long,
                        register: () -> Boolean, unregister: () -> Unit): JSONObject {
        val measure = measures[key] ?: return result("unsupported", "unknown_sensor")
        if (!register()) return result("unavailable", "registration_failed")
        try {
            val values = samples.poll(timeoutMs, TimeUnit.MILLISECONDS)
                ?: return result("unavailable", "no_sample").put("timeoutMs", timeoutMs)
            val axes = values.take(measure.axes)
            if (axes.size != measure.axes || axes.any { !it.isFinite() }) return result("error", "invalid_sample")
            return result("available").put("sensor", key).put("unit", measure.unit).put("values", JSONArray(axes))
        } finally {
            unregister()
        }
    }
}
