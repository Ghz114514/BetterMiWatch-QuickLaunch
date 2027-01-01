package com.ghzzz.bmw.ql.ui

import android.graphics.Bitmap
import android.util.AtomicFile
import com.ghzzz.bmw.ql.apps.AppEntry
import java.io.*
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.LocalDate
import java.util.zip.CRC32

/**
 * Disposable, app-private preview pixels for configured apps only. No labels, targets or Intents.
 * Called on IO after a live package check. Never used for a launch or identity decision.
 */
internal class FaceStore(private val folder: File) {
    private val size = 112
    private val bytes = size * size * 4
    private val pattern = Regex("[0-9a-f]{64}\\.face")
    private val day get() = LocalDate.now().toEpochDay()

    fun key(e: AppEntry, theme: Int): String {
        val source = "v1|$theme|$day|${e.id}|${e.modified}|${e.target.firstInstallTime}|${e.target.signers.sorted()}"
        val id = MessageDigest.getInstance("SHA-256").digest(source.toByteArray())
        val hex = "0123456789abcdef"
        return buildString {
            id.forEach { b -> append(hex[b.toInt() ushr 4 and 15]); append(hex[b.toInt() and 15]) }
            append(".face")
        }
    }

    @Synchronized
    fun read(key: String): IconArt? {
        if (!pattern.matches(key)) return null
        val file = File(folder, key)
        if (file.length() != bytes + 8L) return null
        return try {
            DataInputStream(file.inputStream()).use { input ->
                val data = ByteArray(bytes)
                val light = input.readFloat()
                if (!light.isFinite() || light !in 0f..1f) return null
                val crc = input.readInt()
                input.readFully(data)
                if (CRC32().apply { update(data) }.value.toInt() != crc) return null
                val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(data))
                IconArt(bitmap, light)
            }
        } catch (_: Exception) { null }
    }

    @Synchronized
    fun update(writes: Map<String, IconArt>, keep: Set<String>) {
        if (!folder.isDirectory && !folder.mkdirs()) return
        // Clear only our own stale entries, including previous dates and removed installs.
        folder.listFiles()?.forEach { file ->
            if (pattern.matches(file.name) && file.name !in keep) file.delete()
        }
        for ((name, icon) in writes) {
            if (!pattern.matches(name) || name !in keep || icon.bitmap.byteCount != bytes) continue
            val data = ByteArray(bytes)
            icon.bitmap.copyPixelsToBuffer(ByteBuffer.wrap(data))
            val file = AtomicFile(File(folder, name))
            val stream = try { file.startWrite() } catch (_: IOException) { continue }
            try {
                val out = DataOutputStream(stream)
                out.writeFloat(icon.highlight)
                out.writeInt(CRC32().apply { update(data) }.value.toInt())
                out.write(data)
                out.flush()
                file.finishWrite(stream)
            } catch (_: IOException) { file.failWrite(stream) }
        }
    }
}
