package app.vivy.android

/** JVM policy check with the Android SDK jar on the classpath. No launcher or device access. */
fun main() {
    check(AndroidSurfaces.widgetState(false, false, 0) == "unsupported")
    check(AndroidSurfaces.widgetState(true, false, 0) == "unavailable")
    check(AndroidSurfaces.widgetState(true, true, 0) == "not_placed")
    check(AndroidSurfaces.widgetState(true, true, 2) == "available")
}
