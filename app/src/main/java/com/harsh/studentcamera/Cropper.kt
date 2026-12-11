package com.harsh.studentcamera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Cuts each photo down to the frame drawn on the viewfinder.
 *
 * At the moment of capture we store where the frame sat on screen (a small ".crop" file next to the
 * pending photo). Later, in the background saver, that box is mapped onto the full-resolution image
 * and only that part is decoded and saved. Works in steps that survive a crash at any point.
 */
object Cropper {

    data class Spec(val viewW: Float, val viewH: Float, val left: Float, val top: Float, val right: Float, val bottom: Float)

    fun specFile(temp: File) = File(temp.path + ".crop")
    private fun partFile(temp: File) = File(temp.path + ".part")

    /** Gives up on cropping this photo: the full photo is kept. */
    fun discard(temp: File) {
        partFile(temp).delete()
        specFile(temp).delete()
    }

    fun writeSpec(temp: File, spec: Spec) {
        specFile(temp).writeText(
            listOf(spec.viewW, spec.viewH, spec.left, spec.top, spec.right, spec.bottom)
                .joinToString(",") { String.format(Locale.US, "%.3f", it) }
        )
    }

    private fun readSpec(temp: File): Spec? = runCatching {
        val v = specFile(temp).readText().split(",").map { it.trim().toFloat() }
        Spec(v[0], v[1], v[2], v[3], v[4], v[5])
    }.getOrNull()

    /** Crops `temp` in place if a crop is pending for it. Safe to call again after a crash. */
    fun applyIfPending(temp: File) {
        val part = partFile(temp)
        val specF = specFile(temp)
        // Crash after the spec was cleared but before the swap: the cropped file is ready, finish the swap.
        if (!specF.exists()) {
            if (part.exists()) {
                temp.delete()
                part.renameTo(temp)
            }
            return
        }
        val spec = readSpec(temp)
        if (spec == null) { specF.delete(); return }

        crop(temp, part, spec)
        specF.delete()
        temp.delete()
        if (!part.renameTo(temp)) throw java.io.IOException("Could not finish cropping")
    }

    private fun rotationOf(file: File): Int =
        when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }

    /**
     * Maps the on-screen frame onto the sensor image. Returns left, top, right, bottom in the
     * file's own (unrotated) pixels. Pure maths, unit tested.
     */
    fun sensorBox(rotation: Int, rawWidth: Int, rawHeight: Int, spec: Spec): IntArray {
        val rawW = rawWidth.toFloat()
        val rawH = rawHeight.toFloat()
        // Size of the photo as it is seen upright (on screen).
        val upW = if (rotation == 90 || rotation == 270) rawH else rawW
        val upH = if (rotation == 90 || rotation == 270) rawW else rawH

        // The viewfinder shows the photo scaled to fill and centred (PreviewView FILL_CENTER).
        val scale = maxOf(spec.viewW / upW, spec.viewH / upH)
        fun mapX(x: Float) = (upW / 2f + (x - spec.viewW / 2f) / scale).coerceIn(0f, upW)
        fun mapY(y: Float) = (upH / 2f + (y - spec.viewH / 2f) / scale).coerceIn(0f, upH)
        val x0 = mapX(spec.left); val x1 = mapX(spec.right)
        val y0 = mapY(spec.top); val y1 = mapY(spec.bottom)

        val box = when (rotation) {
            90 -> floatArrayOf(y0, rawH - x1, y1, rawH - x0)
            180 -> floatArrayOf(rawW - x1, rawH - y1, rawW - x0, rawH - y0)
            270 -> floatArrayOf(rawW - y1, x0, rawW - y0, x1)
            else -> floatArrayOf(x0, y0, x1, y1)
        }
        return intArrayOf(
            box[0].roundToInt().coerceIn(0, rawWidth), box[1].roundToInt().coerceIn(0, rawHeight),
            box[2].roundToInt().coerceIn(0, rawWidth), box[3].roundToInt().coerceIn(0, rawHeight),
        )
    }

    /**
     * Quick, screen-sized picture of what will be saved (cropped if a frame is set),
     * decoded straight from the camera file. Used for the preview after each shot.
     */
    fun previewBitmap(src: File, spec: Spec?, maxSide: Int): Bitmap? {
        val rotation = rotationOf(src)
        val decoder = (if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(src.path)
        else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(src.path, false)) ?: return null
        try {
            val r = if (spec != null) {
                val b = sensorBox(rotation, decoder.width, decoder.height, spec)
                Rect(b[0], b[1], b[2], b[3])
            } else Rect(0, 0, decoder.width, decoder.height)
            if (r.width() < 16 || r.height() < 16) return null
            var sample = 1
            while (maxOf(r.width(), r.height()) / (sample * 2) >= maxSide) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = decoder.decodeRegion(r, opts) ?: return null
            if (rotation == 0) return bmp
            val turned = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
            if (turned !== bmp) bmp.recycle()
            return turned
        } finally {
            decoder.recycle()
        }
    }

    private fun crop(src: File, out: File, spec: Spec) {
        val rotation = rotationOf(src)
        val decoder = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(src.path)
        else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(src.path, false)
        decoder ?: throw java.io.IOException("Could not read photo")
        try {
            val b = sensorBox(rotation, decoder.width, decoder.height, spec)
            val r = Rect(b[0], b[1], b[2], b[3])
            if (r.width() < 16 || r.height() < 16) throw java.io.IOException("Frame is outside the photo")

            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            var bmp = decoder.decodeRegion(r, opts) ?: throw java.io.IOException("Could not crop photo")
            if (rotation != 0) {
                val turned = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
                if (turned !== bmp) bmp.recycle()
                bmp = turned
            }
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 100, it) }
            bmp.recycle()
            copyExif(src, out)
        } finally {
            decoder.recycle()
        }
    }

    /** Keeps date and camera details; the new file is already upright. */
    private fun copyExif(src: File, out: File) = runCatching {
        val a = ExifInterface(src.path)
        val b = ExifInterface(out.path)
        listOf(
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FLASH,
        ).forEach { tag -> a.getAttribute(tag)?.let { b.setAttribute(tag, it) } }
        b.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        b.saveAttributes()
    }
}
