package com.samgoldsteinm.kestrellab.emulation

import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import com.samgoldsteinm.kestrellab.KestrelApp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A game's picture saved where the player keeps their pictures: Pictures/Kestrel Lab, which the Photos and Files apps
 * show. MediaStore takes new pictures from any app without a permission (Android 10 and later, all Kestrel Lab runs on).
 */
object Screenshots {
    const val FOLDER = "Kestrel Lab"

    /** The game's name and the time, without what a file name can't hold. */
    fun name(title: String, at: Date): String {
        val clean = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(60).trim().ifEmpty { "Game" }
        return "$clean ${SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(at)}.png"
    }

    /** How many times its own size a picture is saved: about 1000 pixels high, so small consoles' pixels stay sharp. */
    fun scale(height: Int) = (1000 / height.coerceAtLeast(1)).coerceIn(1, 4)

    /** What the game shows now, at the shape it has on screen, its pixels kept sharp. Off the main thread. */
    fun take(): Bitmap? {
        val data = Native.picture() ?: return null
        val width = data[0]
        val height = data[1]
        if (width <= 0 || height <= 0) return null
        val shape = data[2] / 10000f
        val own = Bitmap.createBitmap(data, 3, width, width, height, Bitmap.Config.ARGB_8888)
        val tall = height * scale(height)
        return Bitmap.createScaledBitmap(own, Math.round(tall * shape).coerceAtLeast(1), tall, false)
    }

    /** Saves it and says where, or what went wrong, in words for the player. Off the main thread. */
    fun save(picture: Bitmap, title: String): String {
        val resolver = KestrelApp.context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name(title, Date()))
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull()
            ?: return "The screenshot couldn't be saved: the device's pictures can't be written to now."
        val written = runCatching {
            resolver.openOutputStream(uri)?.use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) } == true
        }.getOrDefault(false)
        if (!written) {
            runCatching { resolver.delete(uri, null, null) }
            return "The screenshot couldn't be saved. Check the free space."
        }
        runCatching { resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) }
        return "Screenshot saved to Pictures › $FOLDER."
    }
}
