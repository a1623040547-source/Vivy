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
    val revision: Long, val signer: String, val firstInstallTime: Long,
    val bound: Boolean = false, val available: Boolean = true
) {
    val key get() = component.flattenToString() + "@" + signer
}

/** Local identity pins, not permissions. Use off the UI thread and re-resolve at dispatch. */
internal object DeviceEntries {
    const val OPEN = "app.vivy.action.OPEN_V1"
    private val validId = Regex("[a-z][a-z0-9_]{0,30}")

    private fun scan(host: Main, target: String?, reviewing: String? = null): List<DeviceEntry> {
        val pm = host.packageManager
        val flags = PackageManager.MATCH_DEFAULT_ONLY or PackageManager.GET_META_DATA
        val reserved = host.skills.library.installed().map { it.id }.toSet()
        return pm.queryIntentActivities(Intent(OPEN).setPackage(target), flags).mapNotNull { info ->
            runCatching {
                val a = info.activityInfo
                require(a.exported && a.enabled && a.permission.isNullOrEmpty() && a.packageName != host.packageName)
                val id = requireNotNull(a.metaData?.getString("app.vivy.id"))
                require(validId.matches(id) && (id !in reserved || id==reviewing))
                val pkg = pm.getPackageInfo(a.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val cert = pkg.signingInfo!!.apkContentsSigners.single().toByteArray()
                val signer = MessageDigest.getInstance("SHA-256").digest(cert).joinToString("") { "%02x".format(it) }
                val label = info.loadLabel(pm).toString().take(80).filterNot {
                    it.isISOControl() || it.category == CharCategory.FORMAT
                }.trim().ifBlank { a.packageName }
                require(pkg.firstInstallTime > 0)
                DeviceEntry(id, label, ComponentName(a.packageName, a.name), pkg.longVersionCode,
                    signer, pkg.firstInstallTime)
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
        val byId = scan(host, target).groupBy { it.id }
        val ids = if (lookup != null) setOf(lookup)
            else byId.keys + pins.keys().asSequence().filter(validId::matches).toList()
        val result = ids.mapNotNull { id ->
            val candidates = byId[id].orEmpty()
            val pin = if (pins.has(id)) pins.getJSONObject(id) else null
            // Keep existing identity pins visible for revocation. Do not offer new bindings.
            if (pin == null && SkillRepository.internalOnly(id, candidates.singleOrNull()?.component?.packageName.orEmpty()))
                return@mapNotNull null
            val current = if (pin == null) candidates.singleOrNull() ?: return@mapNotNull null
            else {
                val key = pin.getString("key")
                val revision = pin.getLong("revision")
                // A legacy record has no evidence that this is still the original install.
                val installed = if (pin.has("firstInstallTime")) pin.getLong("firstInstallTime") else 0L
                val live = candidates.singleOrNull {
                    it.key == key && it.firstInstallTime == installed && it.revision >= revision
                }
                // A stale row represents only the saved identity, never a replacement's metadata.
                live?.copy(bound = true, available = !SkillRepository.internalOnly(id,live.component.packageName))
                    ?: DeviceEntry(id, id,
                    ComponentName(key.substringBefore('/'), key.substringAfter('/').substringBeforeLast('@')),
                    revision, key.substringAfterLast('@'), installed, bound = true, available = false)
            }
            if (current == change) {
                if (current.bound) pins.remove(id)
                else pins.put(id, JSONObject().put("key", current.key).put("revision", current.revision)
                    .put("firstInstallTime", current.firstInstallTime))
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

    // A collision may be inspected for migration but cannot be bound or invoked.
    fun review(host:Main,id:String) = scan(host,null,id).filter { it.id==id }
    @Synchronized fun list(host: Main) = resolve(host)

    // The only mutation path is explicit local confirmation of this exact installed snapshot.
    @Volatile var generation:Long = 0
        private set
    @Synchronized fun changeBinding(host: Main, confirmed: DeviceEntry) {
        generation++
        try { resolve(host, confirmed) } finally { generation++ }
    }

    @JvmStatic fun trusted(host: Main, id: String): DeviceEntry? = synchronized(this) {
        runCatching { resolve(host, lookup = id).singleOrNull { it.available && it.bound && it.id == id } }.getOrNull()
    }
}
