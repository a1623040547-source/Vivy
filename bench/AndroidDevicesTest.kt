package app.vivy.android

import android.bluetooth.BluetoothAdapter
import java.util.concurrent.ArrayBlockingQueue

fun main() {
    val devices = AndroidDevices
    check(devices.permission("test", false, false).getString("reason") == "permission_not_declared")
    check(devices.permission("test", true, false).getString("status") == "permission_required")
    check(devices.permission("test", true, true).getString("status") == "available")
    val legacy = devices.permission("android.permission.BLUETOOTH", false, false)
    val missing = devices.permission("android.permission.BLUETOOTH_CONNECT", false, false)
    val denied = devices.permission("android.permission.BLUETOOTH_CONNECT", true, false)
    check(devices.adapterStatus(false, legacy) { error("legacy read") }.getString("reason") == "permission_not_declared")
    check(devices.adapterStatus(false, devices.permission("test", true, false)) { error("denied read") }
        .getString("status") == "permission_required")
    val granted = devices.permission("test", true, true)
    check(devices.adapterStatus(false, granted) { BluetoothAdapter.STATE_ON }.getBoolean("enabled"))
    val on = devices.adapterStatus(true, missing) { BluetoothAdapter.STATE_ON }
    check(on.getString("scope") == "adapter_state" && on.getString("status") == "available")
    check(on.getString("state") == "on" && on.getBoolean("enabled") && !on.getBoolean("declared"))
    check(on.getString("permissionStatus") == "unsupported" && !on.has("reason"))
    val off = devices.adapterStatus(true, denied) { BluetoothAdapter.STATE_OFF }
    check(off.getString("state") == "off" && !off.getBoolean("enabled"))
    check(off.getString("permissionStatus") == "permission_required" && off.getBoolean("declared"))
    check(devices.adapterStatus(true, missing) { BluetoothAdapter.STATE_TURNING_ON }.getString("state") == "turning_on")
    check(devices.adapterStatus(true, denied) { BluetoothAdapter.STATE_TURNING_OFF }.getString("state") == "turning_off")
    val unknown = devices.adapterStatus(true, granted) { -1 }
    check(unknown.getString("status") == "unavailable" && !unknown.has("enabled"))
    var closes = 0
    val samples = ArrayBlockingQueue<FloatArray>(1)
    fun read(key: String, ok: Boolean = true) = devices.sample(key, samples, 10, { ok }, { closes++ })
    check(read("unknown").getString("status") == "unsupported")
    check(read("light", false).getString("reason") == "registration_failed")
    check(closes == 0)
    check(read("light").getString("reason") == "no_sample")
    samples.offer(floatArrayOf(22f, 0f, 0f))
    check(read("light").getJSONArray("values").length() == 1)
    samples.offer(floatArrayOf(1f, 2f, 3f))
    val motion = read("accelerometer")
    check(motion.getString("unit") == "m/s²" && motion.getJSONArray("values").getInt(2) == 3)
    samples.offer(floatArrayOf(1f))
    check(read("gyroscope").getString("reason") == "invalid_sample")
    samples.offer(floatArrayOf(Float.NaN))
    check(read("pressure").getString("reason") == "invalid_sample")
    Thread.currentThread().interrupt()
    check(runCatching { read("proximity") }.exceptionOrNull() is InterruptedException)
    check(closes == 6)
    println("AndroidDevices permission, adapter power, sample and listener lifecycle checks passed")
}
