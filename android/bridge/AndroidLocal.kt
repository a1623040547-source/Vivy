package app.vivy.android

import android.Manifest.permission.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject

/** Blocking environment calls. Permission prompts belong to the visible host. */
internal object AndroidLocal {
    private fun result(status: String, reason: String? = null) =
        JSONObject().put("status", status).put("reason", reason)

    fun call(context: Context, name: String, args: JSONObject, launch: (Intent)->Boolean): JSONObject? {
        if (name !in setOf("android.apps.list", "android.apps.open",
                "android.location.status", "android.location.current")) return null
        if (Looper.myLooper() == Looper.getMainLooper()) return result("error", "worker_required")
        return try {
            when (name) {
                "android.apps.list" -> apps(context, args)
                "android.apps.open" -> open(context, args, launch)
                else -> location(context, args, name == "android.location.current")
            }
        } catch (_: android.content.ActivityNotFoundException) {
            result("unavailable", "no_handler")
        } catch (_: SecurityException) {
            result("permission_required", "system_restricted")
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            result("error", "interrupted")
        } catch (e: RuntimeException) {
            result("error", e.javaClass.simpleName)
        }
    }

    @Suppress("DEPRECATION")
    private fun apps(context: Context, args: JSONObject): JSONObject {
        val pm = context.packageManager
        val query = args.optString("query").trim()
        val offset = args.optInt("offset", 0).coerceAtLeast(0)
        val limit = args.optInt("limit", 20).coerceIn(1, 50)
        val rows = JSONArray()
        val matches = pm.getInstalledPackages(0).asSequence().sortedBy { it.packageName }
            .filter { pkg -> pkg.packageName.contains(query, true) ||
                pkg.applicationInfo?.loadLabel(pm)?.toString()?.contains(query, true) == true }
            .drop(offset).take(limit + 1).toList()
        for (pkg in matches.take(limit)) {
            rows.put(JSONObject().put("package", pkg.packageName)
                .put("label", pkg.applicationInfo?.loadLabel(pm)?.toString()?.take(128))
                .put("version", pkg.versionName).put("versionCode", pkg.longVersionCode)
                .put("launchable", pm.getLaunchIntentForPackage(pkg.packageName) != null))
        }
        val response = result("available").put("scope", "visible_packages_only").put("apps", rows)
        if (matches.size > limit) response.put("nextOffset", offset + limit)
        return response
    }

    private fun visible(context: Context) = (context as? Main)?.visible() == true

    @Suppress("DEPRECATION")
    private fun open(context: Context, args: JSONObject, launch: (Intent)->Boolean): JSONObject {
        val target = args.optString("package").trim()
        if (target.isEmpty()) return result("error", "package_required")
        if (!visible(context)) return result("unavailable", "foreground_required")
        val pm = context.packageManager
        val intent = if (args.has("url")) {
            val uri = Uri.parse(args.optString("url"))
            if (!webLink(uri.scheme, uri.host, uri.userInfo)) return result("unsupported", "web_links_only")
            val link = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(target)
            val candidates = pm.queryIntentActivities(link, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                .filter { it.activityInfo?.packageName == target && it.activityInfo.exported }
            if (candidates.isEmpty()) return result("unavailable", "no_visible_handler")
            if (candidates.size > 1) return result("unavailable", "multiple_handlers")
            link.setClassName(target, candidates.single().activityInfo.name)
        } else pm.getLaunchIntentForPackage(target) ?: return result("unavailable", "not_visible_or_launchable")
        if (!visible(context)) return result("unavailable", "foreground_required")
        if (!launch(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) return result("unavailable", "scope_changed")
        return result("available").put("package", target).put("action", "launch_requested")
    }

    internal fun webLink(scheme: String?, host: String?, user: String?) =
        scheme in setOf("https", "http") && !host.isNullOrBlank() && user == null

    internal fun fresh(ageMs: Long) = ageMs in 0..30_000L

    private fun age(fix: Location) = (SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos) / 1_000_000L

    @Suppress("DEPRECATION")
    private fun location(context: Context, args: JSONObject, read: Boolean): JSONObject {
        val manager = context.getSystemService(LocationManager::class.java)
            ?: return result("unsupported", "no_location_service")
        val fine = context.checkSelfPermission(ACCESS_FINE_LOCATION) == PERMISSION_GRANTED
        if (!fine && context.checkSelfPermission(ACCESS_COARSE_LOCATION) != PERMISSION_GRANTED)
            return result("permission_required", "foreground_location")
        if (!visible(context)) return result("unavailable", "foreground_required")
        if (!manager.isLocationEnabled) return result("unavailable", "location_disabled")
        val providers = manager.getProviders(true).filter {
            it == LocationManager.NETWORK_PROVIDER || (it == LocationManager.GPS_PROVIDER && fine) ||
                (android.os.Build.VERSION.SDK_INT >= 31 && it == LocationManager.FUSED_PROVIDER)
        }
        if (providers.isEmpty()) return result("unavailable", "no_eligible_provider")
        val response = result("available").put("precision", if (fine) "fine" else "approximate")
            .put("maxAgeMs", 30_000)
        if (!read) return response
        val received = CountDownLatch(1)
        val fix = AtomicReference<Location>()
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (fresh(age(location)) && location.hasAccuracy()) {
                    val prior=fix.get()
                    if(prior==null || location.accuracy<prior.accuracy)fix.set(location)
                    received.countDown()
                } else stale = true
            }
            @Volatile var stale = false
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Suppress("OVERRIDE_DEPRECATION")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        try {
            providers.forEach { manager.requestLocationUpdates(it, 1000L, 0f, listener, Looper.getMainLooper()) }
            val deadline = SystemClock.elapsedRealtime() + args.optLong("timeoutMs", 10000).coerceIn(500L, 20000L)
            while (!received.await(100, TimeUnit.MILLISECONDS)) {
                if (!visible(context)) return result("unavailable", "foreground_required")
                if (!manager.isLocationEnabled) return result("unavailable", "location_disabled")
                if (SystemClock.elapsedRealtime() >= deadline)
                    return result("unavailable", if (listener.stale) "stale_or_inaccurate" else "timeout")
            }
            // A network estimate may arrive just before the requested satellite fix.
            val until=minOf(deadline,SystemClock.elapsedRealtime()+1800)
            while(fine && LocationManager.GPS_PROVIDER in providers &&
                fix.get().accuracy>25f && SystemClock.elapsedRealtime()<until){
                if(!visible(context)) return result("unavailable","foreground_required")
                Thread.sleep(75)
            }
        } finally {
            manager.removeUpdates(listener)
        }
        if (!visible(context)) return result("unavailable", "foreground_required")
        val permission = if (fine) ACCESS_FINE_LOCATION else ACCESS_COARSE_LOCATION
        if (context.checkSelfPermission(permission) != PERMISSION_GRANTED)
            return result("permission_required", "permission_changed")
        if (!manager.isLocationEnabled) return result("unavailable", "location_disabled")
        val location = fix.get()
        val elapsed = age(location)
        if (!fresh(elapsed)) return result("unavailable", "stale")
        return response.put("provider",location.provider).put("latitude", location.latitude).put("longitude", location.longitude)
            .put("accuracyMeters", location.accuracy.toDouble()).put("timestampMs", location.time)
            .put("ageMs", elapsed).put("mock", location.isFromMockProvider)
    }
}
