package app.vivy.android

import java.util.concurrent.ArrayBlockingQueue

fun main() {
    val devices = AndroidDevices
    check(devices.permission("test", false, false).getString("reason") == "permission_not_declared")
    check(devices.permission("test", true, false).getString("status") == "permission_required")
    check(devices.permission("test", true, true).getString("status") == "available")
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
    println("AndroidDevices permission, sample and listener lifecycle checks passed")
}
