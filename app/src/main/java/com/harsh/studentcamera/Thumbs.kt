package com.harsh.studentcamera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface

/** Small, rotation-correct thumbnails with a memory cache. Call off the main thread. */
object Thumbs {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun cached(uri: String, sizePx: Int): Bitmap? = cache.get("$uri@$sizePx")

    fun forget(uri: String?) {
        if (uri == null) return
        cache.snapshot().keys.filter { it.startsWith("$uri@") }.forEach { cache.remove(it) }
    }

    /** Screen-sized image for the full-screen viewer; not cached, so thumbnails stay in memory. */
    fun loadLarge(context: Context, uriString: String, sizePx: Int): Bitmap? = load(context, uriString, sizePx, false)

    fun load(context: Context, uriString: String, sizePx: Int, useCache: Boolean = true): Bitmap? {
        val key = "$uriString@$sizePx"
        if (useCache) cache.get(key)?.let { return it }
        val uri = Uri.parse(uriString)
        val resolver = context.contentResolver
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= sizePx && bounds.outHeight / (sample * 2) >= sizePx) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null
            val orientation = resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
            val degrees = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            val out = if (degrees != 0f) {
                Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees) }, true)
            } else bmp
            if (useCache) cache.put(key, out)
            out
        }.getOrNull()
    }
}
