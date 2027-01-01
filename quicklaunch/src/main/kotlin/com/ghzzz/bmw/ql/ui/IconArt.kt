package com.ghzzz.bmw.ql.ui

import android.content.res.Resources
import android.graphics.*
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import com.ghzzz.bmw.ql.domain.Glass
import com.ghzzz.bmw.ql.apps.AppEntry
import kotlinx.coroutines.*
import java.io.File
import kotlin.math.*

data class IconArt(val bitmap: Bitmap, val highlight: Float)
data class FaceArt(val id: String, val name: String, val icon: IconArt)
data class Tray(val track: GlassTrack, val faces: List<FaceArt>, val glass: Glass)

/** The cache only owns app assets. It never receives a screenshot or the underlying window. */
class ArtCache(private val resources: Resources, cacheDir: File, private val io: CoroutineScope) {
    private val disk = FaceStore(File(cacheDir, "ql_faces"))
    private val workers = Dispatchers.IO.limitedParallelism(2)
    private val writer = Dispatchers.IO.limitedParallelism(1)
    @Volatile private var retained: Set<String>? = null
    private val icons = object : LruCache<String, IconArt>(1200 * 1024) {
        override fun sizeOf(key: String, value: IconArt) = value.bitmap.allocationByteCount
    }
    @Volatile private var track: Pair<String, GlassTrack>? = null

    fun icon(entry: AppEntry, config: Int): IconArt = icon(entry, disk.key(entry, config), null)

    private fun icon(entry: AppEntry, key: String, pending: MutableMap<String,IconArt>?): IconArt {
        icons.get(key)?.let { return it }
        if (pending != null) disk.read(key)?.let { icons.put(key, it); return it }
        val value = try {
            val source = entry.icon()
            IconNormalizer.create(source).also { if (source != null) pending?.put(key, it) }
        } catch (_: RuntimeException) { return IconNormalizer.create(null) }
        icons.put(key, value)
        return value
    }

    suspend fun prepare(entries: List<AppEntry>, glass: Glass, config: Int, onShell: (() -> Unit)? = null): Tray {
        require(entries.isNotEmpty())
        val key = "${entries.size.coerceAtMost(3)}|$glass"
        val shell = track?.takeIf { it.first == key }?.second
            ?: GlassTrack.load(resources, entries.size, glass).also { track = key to it }
        onShell?.invoke()
        val writes = java.util.concurrent.ConcurrentHashMap<String, IconArt>()
        val keys = entries.map { disk.key(it, config) }
        val faces = coroutineScope {
            entries.mapIndexed { index, e ->
                async(workers) { FaceArt(e.id, e.label, icon(e, keys[index], writes)) }
            }.awaitAll()
        }
        val keep = keys.toSet()
        if (writes.isNotEmpty() || retained != keep) io.launch(writer) {
            try { disk.update(writes, keep); retained = keep }
            catch (_: Exception) { /* Cache failures must not affect the tray. */ }
        }
        return Tray(shell, faces, glass)
    }

    fun forgetStored() {
        io.launch(writer) { runCatching { disk.update(emptyMap(), emptySet()) }; retained = null }
    }
    fun hidden() { icons.trimToSize(640 * 1024) }
    fun trim() { icons.evictAll(); track = null }
}

object IconNormalizer {
    private const val SIDE = 112
    private const val R = SIDE * .5f

    fun create(original: Drawable?): IconArt {
        val icon = original?.constantState?.newDrawable()?.mutate() ?: original
        val src = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val c = Canvas(src)
        if (icon == null) {
            paint.color = 0xff3a414b.toInt()
            c.drawCircle(R, R, R, paint)
            paint.color = Color.WHITE
            for (j in 0..1) for (i in 0..1) c.drawCircle(42f + i * 28, 42f + j * 28, 10f, paint)
        } else {
            val before = Rect(icon.bounds)
            val ratio = if (icon.intrinsicWidth <= 0 || icon.intrinsicHeight <= 0) 1f
                else icon.intrinsicWidth / icon.intrinsicHeight.toFloat()
            val x = (R * min(1f, ratio)).roundToInt().coerceAtLeast(1)
            val y = (R * min(1f, 1f / ratio)).roundToInt().coerceAtLeast(1)
            try {
                icon.setBounds(SIDE / 2 - x, SIDE / 2 - y, SIDE / 2 + x, SIDE / 2 + y)
                icon.draw(c)
            } finally { icon.bounds = before }
        }
        val a = IntArray(SIDE * SIDE)
        src.getPixels(a, 0, SIDE, 0, 0, SIDE, SIDE)
        var l = SIDE; var t = SIDE; var r = -1; var b = -1
        var count = 0; var vivid = 0
        val histogram = IntArray(256)
        for (i in a.indices) {
            val p = a[i]
            if (Color.alpha(p) < 128) continue
            val x = i % SIDE
            val y = i / SIDE
            l = min(l, x); r = max(r, x); b = max(b, y); t = min(t, y)
            val red = Color.red(p); val g = Color.green(p); val blue = Color.blue(p)
            histogram[(red * 54 + g * 183 + blue * 19) shr 8]++
            if (maxOf(red, g, blue) - minOf(red, g, blue) > 100) vivid++
            count++
        }
        if (count == 0) return create(null)
        var median = 0
        var remaining = count / 2
        while (median < 255 && remaining > histogram[median]) { remaining -= histogram[median]; median++ }
        val light = when {
            median > 209 -> .45f
            vivid > count / 2 -> .75f
            else -> 1f
        }
        val w = r + 1 - l; val h = b + 1 - t
        val maxDim = max(w, h).toFloat()
        val bounds = Rect(l, t, r + 1, b + 1)
        val edges = Array(3) { IntArray(256) }
        var edgeCount = 0
        val centerX = (r+l)*.5f
        val centerY = (b+t)*.5f
        var inCorner = 0
        for (y in t..b) for (x in l..r) {
            val dx = x - centerX
            val dy = y - centerY
            val d2 = dx*dx + dy*dy
            val px = a[y * SIDE + x]
            if (Color.alpha(px) < 128) continue
            if (d2 > .27f * maxDim * maxDim) inCorner++
            if (d2 > .18f * maxDim * maxDim && (x + y) % 5 == 0) {
                edges[0][Color.red(px)]++
                edges[1][Color.green(px)]++
                edges[2][Color.blue(px)]++
                edgeCount++
            }
        }
        val round = inCorner < count * .008f && w.toFloat() / h in .9f..1.1f && count > w * h * .66f
        val adaptive = original is AdaptiveIconDrawable
        val scale = if (round || adaptive) SIDE / maxDim else SIDE * .98f / hypot(w.toFloat(), h.toFloat())
        val dest = RectF(R - w * scale / 2, R - h * scale / 2, R + w * scale / 2, R + h * scale / 2)
        val out = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val surface = Canvas(out)
        val edge = if (edgeCount > 0 && (count > w * h * .64f || adaptive)) {
            fun channel(i: Int): Int {
                var remainingPixels = edgeCount / 2
                for (c in edges[i].indices) {
                    remainingPixels -= edges[i][c]
                    if (remainingPixels < 0) return c
                }
                return 255
            }
            Color.rgb(channel(0), channel(1), channel(2))
        } else if (median >= 125) 0xff30333b.toInt() else 0xffe7e9ed.toInt()
        paint.color = edge
        surface.drawCircle(R, R, R, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
        paint.alpha = 255
        surface.drawBitmap(src, bounds, dest, paint)
        // Only the app's own face is shaded. The focus light is composited by ArcRenderer.
        paint.shader = LinearGradient(0f, 0f, 0f, SIDE.toFloat(),
            intArrayOf(Color.argb((13 * light).roundToInt(),255,255,255),0x00ffffff,0x00080a10,
                if (median < 46) 0x0d080a10 else 0x1a080a10), floatArrayOf(0f,.36f,.58f,1f), Shader.TileMode.CLAMP)
        surface.drawRect(0f, 0f, SIDE.toFloat(), SIDE.toFloat(), paint)
        paint.shader = null
        paint.color = Color.argb((35 * light).roundToInt(),255,255,255)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.6f
        paint.strokeCap = Paint.Cap.ROUND
        surface.drawArc(1f, 1f, SIDE - 1f, SIDE - 1f, 203f, 93f, false, paint)
        return IconArt(out, light)
    }
}
