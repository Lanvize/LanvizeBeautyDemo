package com.lanvize.beauty.beauty

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.lanvize.beauty.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.max

/**
 * Persistent storage for user custom virtual backgrounds.
 *
 * Saves Photo Picker images to internal storage ([Context.getFilesDir]/`virtual_bg/`),
 * indexes (id / name / filename) as JSON in SharedPreferences for restore after restart.
 * All methods are synchronous blocking (file I/O); callers must run on an IO thread.
 */
object VirtualBackgroundStore {

    private const val DIR = "virtual_bg"
    private const val PREFS = "virtual_bg_prefs"
    private const val KEY_INDEX = "index"

    /** One custom background record. [file] is the absolute internal storage path. */
    data class Entry(val id: String, val name: String, val file: String)

    /** Load all custom backgrounds in add order. Skips entries whose files are missing. */
    fun loadEntries(context: Context): List<Entry> {
        val raw = prefs(context).getString(KEY_INDEX, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = obj.optString("id").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val name = obj.optString("name")
                val file = obj.optString("file")
                Entry(id, name, file).takeIf { File(it.file).exists() }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Copy [uri] to internal storage and append to index; returns new entry.
     * Null on failure (unreadable source, or a copy the platform decoder cannot read).
     * Name auto-generated from existing count via localized string resource.
     */
    fun add(context: Context, uri: Uri): Entry? {
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        val fileName = "${UUID.randomUUID()}.jpg"
        val target = File(dir, fileName)
        val ok = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
        }.isSuccess
        if (!ok || !target.exists()) return null
        if (decodeBounds(target.absolutePath).outWidth <= 0) {
            target.delete()
            return null
        }

        val existing = loadEntries(context)
        val entry = Entry(
            id = "custom_${UUID.randomUUID()}",
            name = context.getString(R.string.panel_virtual_custom_name, existing.size + 1),
            file = target.absolutePath,
        )
        persist(context, existing + entry)
        return entry
    }

    /** Delete record and file for the given id. */
    fun remove(context: Context, id: String) {
        val remaining = loadEntries(context).filterNot { entry ->
            if (entry.id == id) {
                runCatching { File(entry.file).delete() }
                true
            } else {
                false
            }
        }
        persist(context, remaining)
    }

    /**
     * Decode entry image to Bitmap (for `VirtualSource.create` and thumbnail reuse).
     * Downsampled so longest edge is within [maxEdge] to limit memory use.
     * Null when the file is missing or not a decodable image.
     */
    fun decodeBitmap(file: String, maxEdge: Int = 1080): Bitmap? {
        val bounds = decodeBounds(file)
        val longest = max(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return null
        var sample = 1
        while (longest / sample > maxEdge) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file, opts)
    }

    /**
     * Bitmap for `VirtualSource.create`: the SDK requires a non-null Bitmap and re-applies its current
     * source on every enable, which can happen after the entry file was deleted. Falls back to a 1x1
     * transparent bitmap so a stale source cannot crash the SDK render path.
     */
    fun decodeSourceBitmap(file: String): Bitmap =
        decodeBitmap(file) ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

    private fun decodeBounds(file: String): BitmapFactory.Options =
        BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            BitmapFactory.decodeFile(file, this)
        }

    private fun persist(context: Context, entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { entry ->
            arr.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("name", entry.name)
                    .put("file", entry.file)
            )
        }
        prefs(context).edit().putString(KEY_INDEX, arr.toString()).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
