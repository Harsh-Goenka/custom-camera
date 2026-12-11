package com.harsh.studentcamera

import android.content.Context
import android.net.Uri

/** App-wide settings. Session data (prefix, next number) lives in the database. */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var activeSessionId: Long
        get() = sp.getLong("active_session", -1L)
        set(v) = sp.edit().putLong("active_session", v).apply()

    var frameWidthMm: Float
        get() = sp.getFloat("frame_w", 35f)
        set(v) = sp.edit().putFloat("frame_w", v).apply()

    var frameHeightMm: Float
        get() = sp.getFloat("frame_h", 45f)
        set(v) = sp.edit().putFloat("frame_h", v).apply()

    /** "usb" or "phone" */
    var saveTarget: String
        get() = sp.getString("save_target", "phone") ?: "phone"
        set(v) = sp.edit().putString("save_target", v).apply()

    var usbTreeUri: Uri?
        get() = sp.getString("usb_tree", null)?.let { Uri.parse(it) }
        set(v) = sp.edit().putString("usb_tree", v?.toString()).apply()

    /** 0 = off, 1 = auto, 2 = on */
    var flashMode: Int
        get() = sp.getInt("flash", 0)
        set(v) = sp.edit().putInt("flash", v).apply()

    var hdr: Boolean
        get() = sp.getBoolean("hdr", false)
        set(v) = sp.edit().putBoolean("hdr", v).apply()

    var grid: Boolean
        get() = sp.getBoolean("grid", true)
        set(v) = sp.edit().putBoolean("grid", v).apply()

    /** Save only the part inside the mm frame. */
    var cropToFrame: Boolean
        get() = sp.getBoolean("crop", true)
        set(v) = sp.edit().putBoolean("crop", v).apply()

    /** Show the photo full screen for a moment after each shot. */
    var reviewEnabled: Boolean
        get() = sp.getBoolean("review", true)
        set(v) = sp.edit().putBoolean("review", v).apply()

    /** How long the photo stays up, 1–5 seconds. */
    var reviewSeconds: Int
        get() = sp.getInt("review_secs", 2).coerceIn(1, 5)
        set(v) = sp.edit().putInt("review_secs", v.coerceIn(1, 5)).apply()

    var shutterSound: Boolean
        get() = sp.getBoolean("sound", true)
        set(v) = sp.edit().putBoolean("sound", v).apply()

    val useUsb: Boolean
        get() = saveTarget == "usb" && usbTreeUri != null
}
