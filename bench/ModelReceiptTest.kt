package app.vivy.android

import java.io.File
import org.json.*

private val path = "application/verification/model_receipt.json"
private val raw = File(path).readText()
private val resource = JSONObject(File("application/skills/vivy_core/skills/ui_preview/resources/model_replay.json").readText())
private val request = JSONObject(resource.getJSONArray("entries").getJSONObject(0).getString("text")).getJSONObject("args")

private fun runProbe(change: (JSONObject, JSONArray) -> Unit): Boolean {
    val scenario = PreviewCase(request, JSONObject().put(path, raw), true)
    val input = scenario.request
    val options = PreviewFixture.options(input)!!
    val data = input.getJSONObject("data")
    val steps = options.getJSONArray("faults")
    change(data, steps)
    val fixture = PreviewFixture(steps, ModelStreamFixture())
    val returned = runCatching { receiptProbe(data.put("_fixture", fixture)) }.getOrDefault(false)
    val passed = returned && fixture.report().getBoolean("matched")
    val result = JSONObject().put("passed", passed)
    val receipt = JSONObject().put("ok", true).put("data", result)
    scenario.assess(receipt)
    check(!result.getBoolean("effectVerified"))
    if (!passed) check(receipt.getString("code") == "check_failed")
    return receipt.getBoolean("ok") && result.getBoolean("assertionsPassed")
}

private fun retryLifecycle() {
    val retry = ModelFailure.Retry()
    check(retry.schedule(ModelFailure("timeout"), 2000))
    val saved = retry.save("a")
    val due = ModelFailure.Retry.restore(saved, "a").remaining(2400)
    check(due == 600L && ModelFailure.Retry.restore(saved, "b").remaining(2400) == 0L)
    var clock = 100L
    val sleeps = mutableListOf<Long>()
    ModelFailure.Retry.await(due, { clock }, { true }) { ms ->
        sleeps.add(ms)
        clock += minOf(375L, ms)
    }
    check(sleeps == listOf(600L, 225L))
    var owner = true
    val abort = runCatching {
        ModelFailure.Retry.await(due, { clock }, { owner }) {
            clock += it
            owner = false
        }
    }
    check(abort.exceptionOrNull() is java.io.EOFException)
    println("Restored only the owning checkpoint, handled early wake and ownership loss")
}

fun main() {
    retryLifecycle()
    check(File(request.getJSONArray("files").getString(0)).isFile)
    check(runProbe { _, _ -> })
    check(!runProbe { _, steps -> steps.put(1, steps.getJSONObject(0)) })
    check(!runProbe { _, steps -> steps.put(3, steps.getJSONObject(1)) })
    for ((end, code) in mapOf("timeout" to "timeout", "disconnect" to "network", "eof" to "incomplete_stream")) {
        check(runProbe { data, steps ->
            val step = steps.getJSONObject(0)
            step.put("end", end).put("wire", step.getString("wire").substringBefore("\n\n")+"\n\n")
            data.getJSONArray("expectedErrors").put(0, code)
        })
    }
    check(runProbe { data, steps ->
        steps.getJSONObject(0).put("wire","data: {broken}\n\n")
        data.getJSONArray("expectedErrors").put(0, "protocol")
    })
    for ((field, value) in mapOf("ok" to false, "id" to "older", "asset" to "other")) {
        check(!runProbe { _, steps ->
            val service = steps.getJSONObject(2)
            service.put("body",JSONObject(service.getString("body")).put(field,value).toString())
        })
    }
    check(!runProbe { _, steps -> steps.getJSONObject(2).put("status",503) })
    check(!runProbe { _, steps -> steps.put(steps.getJSONObject(2)) })
    val faults = JSONObject(raw).getJSONObject("data").getJSONObject("_verification").getJSONArray("faults")
    val repeated = PreviewFixture(JSONArray().put(faults[0]).put(faults[0]),ModelStreamFixture())
    check(repeated.apply("model").getBoolean("retry"))
    check(!repeated.apply("model").getBoolean("retry"))
    val start = System.nanoTime()
    repeat(100) { check(runProbe { _, _ -> }) }
    println("model_receipt: recovery + failure controls passed, 100 warm runs ${(System.nanoTime()-start)/1000000} ms")
}
