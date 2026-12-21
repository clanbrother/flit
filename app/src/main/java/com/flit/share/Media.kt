package com.flit.share

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size

/** A photo or video on this phone. */
data class Media(val uri: Uri, val name: String, val size: Long, val video: Boolean) {
    val id get() = "media:$uri"

    fun pick(context: Context): Pick {
        val resolver = context.applicationContext.contentResolver
        return Pick(id, name, size) {
            listOf(Outgoing(Header(name, size, "")) { resolver.openInputStream(uri) ?: error("Cannot open $name") })
        }
    }
}

fun mediaPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

/** True if the user allowed everything, or on Android 14 a chosen set. */
fun canSeeMedia(context: Context) = mediaPermissions().any {
    context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
}

/** Newest first. With receivedOnly, just what Flit saved, which needs no permission. */
fun loadMedia(context: Context, video: Boolean, receivedOnly: Boolean = false): List<Media> {
    val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE)
    val where = if (receivedOnly) "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" else null
    val args = if (receivedOnly) arrayOf("Download/Flit/%") else null
    val found = mutableListOf<Media>()
    context.contentResolver.query(collection, columns, where, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
        while (c.moveToNext()) {
            val size = c.getLong(2)
            if (size <= 0) continue
            found.add(Media(ContentUris.withAppendedId(collection, c.getLong(0)), c.getString(1) ?: "file", size, video))
        }
    }
    return found
}

private val thumbnails = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

fun thumbnail(context: Context, uri: Uri, side: Int): Bitmap? {
    val key = "$uri@$side"
    return thumbnails.get(key) ?: runCatching {
        context.contentResolver.loadThumbnail(uri, Size(side, side), null)
    }.getOrNull()?.also { thumbnails.put(key, it) }
}

fun appIcon(context: Context, packageName: String): Bitmap? = thumbnails.get(packageName) ?: runCatching {
    val icon = context.packageManager.getApplicationIcon(packageName)
    Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888).also {
        icon.setBounds(0, 0, 144, 144)
        icon.draw(Canvas(it))
    }
}.getOrNull()?.also { thumbnails.put(packageName, it) }
