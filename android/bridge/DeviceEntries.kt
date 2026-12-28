package app.vivy.android

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

internal data class DeviceEntry(
    val id: String, val label: String, val component: ComponentName,
    val revision: Long, val signer: String, val bound: Boolean = false
) {
    val key get() = component.flattenToString() + "@" + signer
}

/** Local identity pins, not permissions. Use off the UI thread and re-resolve at dispatch. */
internal object DeviceEntries {
    const val OPEN = "app.vivy.action.OPEN_V1"
    private val validId = Regex("[a-z][a-z0-9_]{0,30}")

    private fun scan(host: Main, target: String?): List<DeviceEntry> {
        val pm = host.packageManager
        val flags = PackageManager.MATCH_DEFAULT_ONLY or PackageManager.GET_META_DATA
        val reserved = host.skills.library.installed().map { it.id }.toSet()
        return pm.queryIntentActivities(Intent(OPEN).setPackage(target), flags).mapNotNull { info ->
            runCatching {
                val a = info.activityInfo
                require(a.exported && a.enabled && a.permission.isNullOrEmpty() && a.packageName != host.packageName)
                val id = requireNotNull(a.metaData?.getString("app.vivy.id"))
                require(validId.matches(id) && id !in reserved)
                val pkg = pm.getPackageInfo(a.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val cert = pkg.signingInfo!!.apkContentsSigners.single().toByteArray()
                val signer = MessageDigest.getInstance("SHA-256").digest(cert).joinToString("") { "%02x".format(it) }
                val label = info.loadLabel(pm).toString().take(80).filterNot {
                    it.isISOControl() || it.category == CharCategory.FORMAT
                }.trim().ifBlank { a.packageName }
                DeviceEntry(id, label, ComponentName(a.packageName, a.name), pkg.longVersionCode, signer)
            }.getOrNull()
        }
    }

    private fun disk(host: Main) = AtomicFile(File(host.noBackupFilesDir, "device-identities.json"))
    private fun read(disk: AtomicFile) =
        if (disk.baseFile.exists()) JSONObject(disk.readFully().decodeToString()) else JSONObject()

    @JvmStatic fun boundIds(host: Main): List<String> = synchronized(this) {
        runCatching { read(disk(host)).keys().asSequence().filter(validId::matches).toList() }
            .getOrDefault(emptyList())
    }

    // Once pinned, a second package advertising the same id cannot hijack or hide the genuine entry.
    private fun resolve(host: Main, change: DeviceEntry? = null, lookup: String? = null): List<DeviceEntry> {
        val disk = disk(host)
        val pins = read(disk)
        val target = lookup?.let {
            if (!pins.has(it)) return emptyList()
            pins.getJSONObject(it).getString("key").substringBefore('/')
        }
        var dirty = false
        val result = scan(host, target).groupBy { it.id }.mapNotNull { (id, candidates) ->
            val pin = if (pins.has(id)) pins.getJSONObject(id) else null
            val selected = if (pin == null) candidates.singleOrNull() else candidates.singleOrNull {
                it.key == pin.getString("key") && it.revision >= pin.getLong("revision")
            }
            val current = selected?.copy(bound = pin != null) ?: return@mapNotNull null
            if (current == change) {
                if (current.bound) pins.remove(id)
                else pins.put(id, JSONObject().put("key", current.key).put("revision", current.revision))
                dirty = true
            } else if (pin != null && current.revision > pin.getLong("revision")) {
                pin.put("revision", current.revision)
                dirty = true
            }
            current
        }
        check(change == null || change in result)
        if (dirty) {
            val bytes = pins.toString().toByteArray()
            val out = disk.startWrite()
            try {
                out.write(bytes)
                disk.finishWrite(out)
            } catch (e: Exception) {
                disk.failWrite(out)
                throw e
            }
            check(bytes.contentEquals(disk.readFully()))
        }
        return result
    }

    @Synchronized fun list(host: Main) = resolve(host)

    // The only mutation path is explicit local confirmation of this exact installed snapshot.
    @Synchronized fun changeBinding(host: Main, confirmed: DeviceEntry) {
        resolve(host, confirmed)
    }

    @JvmStatic fun trusted(host: Main, id: String): DeviceEntry? = synchronized(this) {
        runCatching { resolve(host, lookup = id).singleOrNull { it.bound && it.id == id } }.getOrNull()
    }
}
