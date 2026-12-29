package app.vivy.android

import org.json.*
import java.io.IOException
import java.util.function.Function

fun retryCase(data:JSONObject):Boolean {
    @Suppress("UNCHECKED_CAST")
    val dependency=data.get("_fixture") as Function<String,JSONObject>
    try { dependency.apply("network"); return false } catch (_:IOException) {}
    if (dependency.apply("response").getInt("status") != 503) return false
    if (dependency.apply("clock").getLong("nowMs") != 36_000_000L) return false
    try { dependency.apply("storage"); return false } catch (_:IOException) {}
    return dependency.apply("lifecycle").getString("event")=="recreate" &&
        dependency.apply("response").getString("body")=="recovered"
}

fun main() {
    val input = JSONObject("""{"data":{"_verification":{"sample":true,"faults":[
        {"kind":"network"},{"kind":"response","status":503},{"kind":"clock","nowMs":36000000},
        {"kind":"storage"},{"kind":"lifecycle","event":"recreate"},
        {"kind":"response","status":200,"body":"recovered"}]}}}""")
    val options=PreviewFixture.options(input)!!
    check(!input.getJSONObject("data").has("_verification"))
    val script=options.getJSONArray("faults")
    val f=PreviewFixture(script)
    val other=PreviewFixture(script)
    check(retryCase(JSONObject().put("_fixture", f)))
    check(f.report().getBoolean("matched") && !f.report().toString().contains("recovered"))
    check(other.report().getInt("consumed")==0 && !other.report().getBoolean("matched"))
    check(runCatching { other.apply("clock") }.isFailure && !other.report().getBoolean("matched"))
    check(runCatching { f.apply("response") }.isFailure && !f.report().getBoolean("matched"))
    for (bad in listOf("""{"kind":"clock","nowMs":-1}""","""{"kind":"response","status":600}""",
        """{"kind":"network","url":"bad"}""","""{"kind":"lifecycle","event":"kill"}""")) {
        check(runCatching { PreviewFixture(JSONArray().put(JSONObject(bad))) }.isFailure)
    }
    val frames=FrameGaps()
    val out=JSONObject()
    frames.tick(10)
    frames.append(out)
    check(!out.has("maxFrameGapMs"))
    frames.tick(16_000_010)
    frames.tick(16_000_010)
    frames.tick(48_000_010)
    frames.append(out)
    check(out.getInt("frameIntervals")==2 && out.getDouble("maxFrameGapMs")==32.0)
    println("PASS: fault sequence and recovery, isolation, mismatch, validation, frame gaps")
}
