package com.ghzzz.bmw.ql.storage

import android.content.Context
import android.util.AtomicFile
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import com.ghzzz.bmw.ql.domain.*
import com.ghzzz.bmw.ql.domain.Target
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

sealed interface Snapshot {
    data class Valid(val value: QuickConfig) : Snapshot
    data class Newer(val schema: Int) : Snapshot
    data object Broken : Snapshot
}
class RevisionConflict : IOException("配置已更新，请重新选择")

internal object ConfigSerializer : Serializer<Snapshot> {
    override val defaultValue = Snapshot.Valid(QuickConfig())

    fun encode(c: QuickConfig): ByteArray {
        val list = JSONArray()
        c.items.forEach { item ->
            list.put(JSONObject().put("component", item.component)
                .put("signers", JSONArray(item.signers.sorted()))
                .put("firstInstallTime", item.firstInstallTime))
        }
        return JSONObject().apply {
            put("schema", 1)
            put("revision", c.revision)
            put("enabled", c.enabled)
            put("items", list)
            put("startPolicy", c.startPolicy.name)
            put("preferred", c.preferred ?: JSONObject.NULL)
            put("lastLaunched", c.lastLaunched ?: JSONObject.NULL)
            put("lastSelected", c.lastSelected ?: JSONObject.NULL)
            put("crownReversed", c.crownReversed)
            put("haptics", c.haptics)
            put("idleMs", c.idleMs)
            put("material", c.material.name)
            put("confirmMode", c.confirmMode.name)
            put("panelLongPress", c.panelLongPress)
        }.toString().toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): Snapshot = try {
        val root = JSONObject(bytes.toString(Charsets.UTF_8))
        val schema = root.getInt("schema")
        if (schema > 1) Snapshot.Newer(schema)
        else {
            require(schema == 1)
            val rows = root.getJSONArray("items")
            require(rows.length() <= QuickConfig.LIMIT)
            val targets = List(rows.length()) { i ->
                val o = rows.getJSONObject(i)
                val signers = o.getJSONArray("signers")
                require(signers.length() in 1..16)
                Target(o.getString("component"),
                    List(signers.length()) { j -> signers.getString(j) }.toSet(), o.getLong("firstInstallTime"))
            }
            fun nullable(name: String): String? = if (root.isNull(name)) null else root.getString(name)
            Snapshot.Valid(QuickConfig(
                root.getLong("revision"), root.getBoolean("enabled"), targets,
                StartPolicy.valueOf(root.getString("startPolicy")), nullable("preferred"), nullable("lastLaunched"),
                root.getBoolean("crownReversed"), root.getBoolean("haptics"), root.getLong("idleMs"),
                Glass.valueOf(root.getString("material")), ConfirmMode.valueOf(root.getString("confirmMode")),
                lastSelected = if (root.has("lastSelected")) nullable("lastSelected") else null,
                panelLongPress = if (root.has("panelLongPress")) root.getBoolean("panelLongPress") else true
            ))
        }
    } catch (_: Exception) {
        Snapshot.Broken
    }

    override suspend fun readFrom(input: InputStream): Snapshot {
        // Most settings fit in one page. Keep the original strict 128 KiB read limit.
        var buffer = ByteArray(4096)
        var total = 0
        while (true) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read < 0) return decode(buffer.copyOf(total))
            total += read
            if (total == buffer.size) {
                if (total == 128 * 1024) return Snapshot.Broken
                buffer = buffer.copyOf(total * 2)
            }
        }
    }

    override suspend fun writeTo(t: Snapshot, output: OutputStream) {
        require(t is Snapshot.Valid)
        output.write(encode(t.value))
    }
}

/** One instance per process. A failed decode is data in its own right; never reset it on read. */
class ConfigRepository(context: Context, scope: CoroutineScope) {
    private val file = File(context.filesDir, "datastore/quick_launch.v1.json")
    private val previous = AtomicFile(File(context.noBackupFilesDir, "quick_launch.previous.json"))
    private val store = DataStoreFactory.create(serializer = ConfigSerializer, scope = scope) { file }
    suspend fun read(): Snapshot = store.data.first()

    suspend fun update(expected: Long, transform: (QuickConfig) -> QuickConfig): QuickConfig =
        commit(expected, null, transform)

    /** Apply an editor's operation to the latest snapshot only if no settings changed underneath it. */
    suspend fun updateSettings(base: QuickConfig, transform: (QuickConfig) -> QuickConfig): QuickConfig =
        commit(base.revision, base, transform)

    private suspend fun commit(expected: Long, base: QuickConfig?, transform: (QuickConfig) -> QuickConfig): QuickConfig {
        val committed = store.updateData { stored ->
            val old = (stored as? Snapshot.Valid)?.value ?: throw IOException("无法写入只读配置")
            if (base == null && old.revision != expected ||
                base != null && (old.revision < expected || !old.sameSettingsAs(base))) throw RevisionConflict()
            val updated = transform(old)
            if (updated == old) stored else {
                withContext(Dispatchers.IO) { writePrevious(old) }
                Snapshot.Valid(updated.copy(revision = Math.addExact(old.revision, 1)))
            }
        }
        return (committed as Snapshot.Valid).value
    }

    suspend fun remember(target: Target) = updateHistory { it.launched(target) }

    suspend fun rememberSelection(target: Target) = updateHistory { it.selected(target) }

    private suspend fun updateHistory(change: (QuickConfig) -> QuickConfig) {
        store.updateData { stored ->
            if (stored !is Snapshot.Valid) return@updateData stored
            val old = stored.value
            val updated = change(old)
            if (updated == old) stored
            else Snapshot.Valid(updated.copy(revision = Math.addExact(old.revision, 1)))
        }
    }

    private fun writePrevious(c: QuickConfig) {
        val stream = previous.startWrite()
        try {
            stream.write(ConfigSerializer.encode(c))
            previous.finishWrite(stream)
        } catch (error: Exception) {
            previous.failWrite(stream)
            throw error
        }
    }

    suspend fun recover(useBackup: Boolean): QuickConfig = withContext(Dispatchers.IO) {
        val updated = store.updateData { stored ->
            if (stored != Snapshot.Broken) throw IOException("拒绝覆盖已有或更高版本配置")
            val recovered = if (useBackup) {
                val saved = ConfigSerializer.decode(previous.readFully())
                (saved as? Snapshot.Valid)?.value ?: throw IOException("没有可恢复的备份")
            } else QuickConfig()
            // Preserve exactly what was on disk when the user explicitly approved recovery.
            if (file.isFile) file.copyTo(File(file.parentFile, "unreadable-" + System.currentTimeMillis() + ".json"))
            Snapshot.Valid(recovered.copy(revision = Math.addExact(recovered.revision, 1)))
        }
        (updated as Snapshot.Valid).value
    }
}
