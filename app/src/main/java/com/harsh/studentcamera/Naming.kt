package com.harsh.studentcamera

/** Pure helpers for file names and frame maths. No Android imports, so they are unit tested. */
object Naming {
    fun fileName(prefix: String, number: Int): String = "$prefix$number.jpg"

    fun baseName(prefix: String, number: Int): String = "$prefix$number"

    /** Letters, digits, dash and underscore only, at most 12 characters. */
    fun cleanPrefix(input: String): String =
        input.trim().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(12)

    /** A safe folder name for a session, e.g. "St. Xavier's School / Class 8" -> "St Xaviers School - Class 8". */
    fun folderName(school: String, group: String): String {
        fun clean(s: String) = s.filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }
            .replace(Regex(" +"), " ").trim()
        val a = clean(school)
        val b = clean(group)
        val joined = if (b.isEmpty()) a else "$a - $b"
        return joined.ifEmpty { "Session" }.take(60)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "—"
        val gb = bytes / 1_000_000_000.0
        return if (gb >= 1) String.format(java.util.Locale.US, "%.1f GB", gb) else String.format(java.util.Locale.US, "%d MB", bytes / 1_000_000)
    }
}

object FrameMath {
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width get() = right - left
        val height get() = bottom - top
    }

    /**
     * Largest box with the aspect ratio widthMm:heightMm that fits inside the view,
     * using `fill` of the available width or height, centred.
     */
    fun fit(viewW: Float, viewH: Float, widthMm: Float, heightMm: Float, fill: Float = 0.62f): Box {
        val ratio = if (widthMm > 0 && heightMm > 0) widthMm / heightMm else 35f / 45f
        var h = viewH * fill
        var w = h * ratio
        val maxW = viewW * 0.86f
        if (w > maxW) {
            w = maxW
            h = w / ratio
        }
        val l = (viewW - w) / 2f
        val t = (viewH - h) / 2f
        return Box(l, t, l + w, t + h)
    }
}
