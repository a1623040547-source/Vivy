package app.vivy.android

import android.os.Debug
import android.os.Process
import android.os.SystemClock
import android.view.Choreographer
import java.io.File
import org.json.JSONObject

/** Opt-in execution window, excluding compiler and PNG export. Frame gaps are callback intervals. */
internal class PreviewMetrics(render: Boolean) : Choreographer.FrameCallback {
    private val scheduler = if (render) Choreographer.getInstance() else null
    private val runtime = Runtime.getRuntime()
    private fun heap() = runtime.totalMemory() - runtime.freeMemory()
    private fun io() = runCatching {
        File("/proc/thread-self/io").readLines().associate { line ->
            line.substringBefore(':') to line.substringAfter(':').trim().toLong()
        }
    }.getOrDefault(emptyMap())
    private val before = io()
    private val memory = heap()
    private val cpu = Process.getElapsedCpuTime()
    private val threadCpu = Debug.threadCpuTimeNanos()
    private val start = SystemClock.elapsedRealtime()
    private val gaps = FrameGaps()

    init { scheduler?.postFrameCallback(this) }
    override fun doFrame(frameTimeNanos: Long) {
        gaps.tick(frameTimeNanos)
        scheduler?.postFrameCallback(this)
    }

    fun close() { scheduler?.removeFrameCallback(this) }

    fun finish(): JSONObject {
        close()
        val out = JSONObject().put("wallMs", SystemClock.elapsedRealtime() - start)
            .put("cpuMs", Process.getElapsedCpuTime() - cpu)
            .put("threadCpuMs", (Debug.threadCpuTimeNanos() - threadCpu) / 1e6)
        val after = heap()
        out.put("heapBytes", after).put("heapDeltaBytes", after - memory)
            .put("nativeBytes", Debug.getNativeHeapAllocatedSize())
        runCatching { File("/proc/self/task").list()?.size }.getOrNull()?.let { out.put("threads", it) }
        val end = io()
        for ((field,key) in listOf("readBytes" to "read_bytes", "writeBytes" to "write_bytes")) {
            val delta = (end[key] ?: continue) - (before[key] ?: continue)
            if (delta >= 0) out.put(field, delta)
        }
        if (scheduler != null) gaps.append(out)
        return out
    }
}

internal class FrameGaps {
    private var last = -1L
    private var count = 0
    private var max = 0L
    fun tick(now: Long) {
        if (now <= last) return
        if (last >= 0) {
            count++
            max = maxOf(max, now - last)
        }
        last = now
    }
    fun append(out: JSONObject) {
        out.put("frameIntervals", count)
        if (count > 0) out.put("maxFrameGapMs", max / 1e6)
    }
}
