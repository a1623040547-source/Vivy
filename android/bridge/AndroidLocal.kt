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
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject

/** Blocking environment calls. Permission prompts belong to the visible host. */
internal object AndroidLocal {
    private fun result(status: String, reason: String? = null) =
        JSONObject().put("status", status).put("reason", reason)

    fun call(context: Context, name: String, args: JSONObject, active:()->Boolean, launch: (Intent)->Boolean): JSONObject? {
        if (name !in setOf("android.apps.list", "android.apps.open",
                "android.location.status", "android.location.current")) return null
        if (Looper.myLooper() == Looper.getMainLooper()) return result("error", "worker_required")
        return try {
            when (name) {
                "android.apps.list" -> apps(context, args)
                "android.apps.open" -> open(context, args, launch)
                else -> location(context, args, name == "android.location.current", active)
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

    internal const val CURRENT_MS = 30_000L
    internal const val RECENT_LIMIT_MS = 180_000L
    internal fun fresh(ageMs: Long) = ageMs in 0..CURRENT_MS

    internal fun rejection(ageMs: Long, accuracy: Float?, maxAge: Long): String? = when {
        ageMs < 0 -> "invalid_time"
        accuracy == null || !accuracy.isFinite() || accuracy < 0 -> "invalid_accuracy"
        ageMs > maxAge -> "stale"
        else -> null
    }

    // On Android 12+ the OS filters all providers to the granted granularity.
    // A provider may still reject registration. Never escalate to precise permission.
    internal fun allowGnss(fine: Boolean, sdk: Int) = fine || sdk >= 31

    internal fun prefer(age: Long, meters: Float, previousAge: Long, previousMeters: Float): Boolean {
        if (fresh(age) != fresh(previousAge)) return fresh(age)
        if (!fresh(age) && age != previousAge) return age < previousAge
        return meters < previousMeters || meters == previousMeters && age < previousAge
    }

    internal fun waitMs(request:Long) = request.coerceIn(500L,30_000L)

    // Throttled coarse subscriptions can receive no callbacks even as the cache advances.
    internal fun refreshDue(index:Int, elapsed:Long, budget:Long):Boolean {
        if (elapsed>=budget) return true // final cache read before unsubscribe
        val at=when(index) { 0 -> 750L; 1 -> 3_000L; else -> return false }
        return elapsed in at until budget
    }

    private fun age(fix: Location): Long {
        val stamp = fix.elapsedRealtimeNanos
        val now = SystemClock.elapsedRealtimeNanos()
        return if (stamp <= 0 || stamp > now) -1 else (now - stamp) / 1_000_000L
    }

    @Suppress("DEPRECATION")
    private fun location(context: Context, args: JSONObject, read: Boolean, active:()->Boolean): JSONObject {
        val manager = context.getSystemService(LocationManager::class.java)
            ?: return result("unsupported", "no_location_service")
        val fine = context.checkSelfPermission(ACCESS_FINE_LOCATION) == PERMISSION_GRANTED
        if (!fine && context.checkSelfPermission(ACCESS_COARSE_LOCATION) != PERMISSION_GRANTED)
            return result("permission_required", "foreground_location")
        if (!visible(context)) return result("unavailable", "foreground_required")
        if (!manager.isLocationEnabled) return result("unavailable", "location_disabled")
        val permission = if (fine) ACCESS_FINE_LOCATION else ACCESS_COARSE_LOCATION
        val providers = manager.getProviders(true).filter {
            it == LocationManager.NETWORK_PROVIDER || (it == LocationManager.GPS_PROVIDER && allowGnss(fine, android.os.Build.VERSION.SDK_INT))
        }.toMutableList()
        // Fused is not guaranteed to appear in getProviders(). It is public since API 31.
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val fused=LocationManager.FUSED_PROVIDER
            try {
                if(manager.hasProvider(fused) && manager.isProviderEnabled(fused)) providers.add(fused)
            } catch (_:SecurityException) {
                if(providers.isEmpty()) return result("unavailable","provider_restricted")
            }
        }
        val maxAge = if (read) args.optLong("maxAgeMs", CURRENT_MS) else CURRENT_MS
        if (maxAge !in 1..RECENT_LIMIT_MS) return result("error", "invalid_max_age")
        val response = result("available").put("precision", if (fine) "fine" else "approximate")
            .put("maxAgeMs", maxAge).put("providers",JSONArray(providers))
        fun unavailable(reason:String) = response.put("status","unavailable").put("reason",reason)
        if (providers.isEmpty()) return unavailable("no_eligible_provider")
        if (!read) return response

        var scopeCheck=0L
        fun lost(force:Boolean=false):JSONObject? {
            if(!visible(context)) return unavailable("foreground_required")
            if(context.checkSelfPermission(permission)!=PERMISSION_GRANTED ||
                !fine && context.checkSelfPermission(ACCESS_FINE_LOCATION)==PERMISSION_GRANTED)
                return result("permission_required","permission_changed")
            if(!manager.isLocationEnabled) return unavailable("location_disabled")
            if(force || SystemClock.elapsedRealtime()>=scopeCheck) {
                if(!active()) return unavailable("scope_changed")
                scopeCheck=SystemClock.elapsedRealtime()+400L
            }
            return null
        }
        val start=SystemClock.elapsedRealtime()
        val timeout=waitMs(args.optLong("timeoutMs",15_000L))
        val deadline=start+timeout
        data class Fix(val location:Location,val cached:Boolean)
        val fix = AtomicReference<Fix>()
        val listener = object : LocationListener {
            @Volatile var reason = "timeout"
            override fun onLocationChanged(location: Location) = consider(location,false)
            @Synchronized fun consider(location: Location, cached:Boolean) {
                val elapsed = age(location)
                val problem = rejection(elapsed, location.accuracy.takeIf { location.hasAccuracy() }, maxAge)
                if (problem != null) {
                    if (reason != "stale") reason = problem
                    return
                }
                val prior = fix.get()?.location
                val previousAge = prior?.let { age(it) } ?: -1
                if (prior == null || previousAge !in 0..maxAge ||
                    prefer(elapsed, location.accuracy, previousAge, prior.accuracy))
                    fix.set(Fix(location,cached))
            }
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Suppress("OVERRIDE_DEPRECATION")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        // Read only for an explicit current request. Approximate fixes may be throttled.
        fun refreshCache():JSONObject? {
            for(provider in providers) {
                lost()?.let { return it }
                try { manager.getLastKnownLocation(provider)?.let { listener.consider(it,true) } }
                catch (_:IllegalArgumentException) { /* provider removed */ }
                catch (_:SecurityException) { lost()?.let { return it } }
            }
            return null
        }
        refreshCache()?.let { return it }
        val cached=fix.get()?.location
        val listening=mutableListOf<String>()
        val gps = LocationManager.GPS_PROVIDER
        val refine = fine && gps in providers && cached != null && cached.accuracy > 25f
        if(cached==null || !fresh(age(cached)) || refine) try {
            for(provider in providers) {
                lost()?.let { return it }
                try {
                    manager.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
                    listening.add(provider)
                } catch (_:IllegalArgumentException) { /* provider removed */ }
                catch (_:SecurityException) { lost()?.let { return it } }
            }
            response.put("listening",JSONArray(listening)).put("timeoutMs",timeout)
            if(listening.isEmpty() && cached==null)return unavailable("provider_rejected")
            var checks=0
            var settle=0L
            while(listening.isNotEmpty()) {
                lost()?.let { return it }
                val now=SystemClock.elapsedRealtime()
                val best=fix.get()?.location
                val elapsed=best?.let { age(it) } ?: -1
                if(best!=null && fresh(elapsed) && elapsed<=maxAge) {
                    if(!fine || gps !in listening || best.accuracy<=25f ||
                        elapsed+1900>=minOf(maxAge,CURRENT_MS)) break
                    if(settle==0L) settle=minOf(deadline, now+1800)
                    if(now>=settle) break
                }
                if(refreshDue(checks,now-start,timeout)) {
                    response.put("cacheRechecks",++checks)
                    refreshCache()?.let { return it }
                    if(now>=deadline) break
                    continue
                }
                Thread.sleep(minOf(100L,deadline-now))
            }
        } finally {
            if(listening.isNotEmpty()) manager.removeUpdates(listener)
        }
        lost(force=true)?.let { return it }
        val selected = fix.get() ?: return unavailable(listener.reason)
            .put("waitedMs",SystemClock.elapsedRealtime()-start)
        val location=selected.location
        val elapsed = age(location)
        if (elapsed !in 0..maxAge) return unavailable("stale")
        response.put("current",fresh(elapsed))
        response.put("source",if(selected.cached)"last_known" else "update")
            .put("waitedMs",SystemClock.elapsedRealtime()-start)
        return response.put("provider",location.provider).put("latitude", location.latitude).put("longitude", location.longitude)
            .put("accuracyMeters", location.accuracy.toDouble()).put("timestampMs", location.time)
            .put("ageMs", elapsed).put("mock", location.isFromMockProvider)
    }
}
