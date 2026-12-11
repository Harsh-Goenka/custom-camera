package com.harsh.studentcamera

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors

/**
 * Saves captured photos one at a time in the background, so the shutter is free for the next student.
 * The captured JPEG first lands in app storage (pending/), then is copied and checked.
 * If the USB is pulled out, the photo stays in pending/ and is retried later — nothing is lost.
 */
object SaveManager {

    interface Listener {
        fun onSaved(photo: Photo)
        fun onFailed(photo: Photo, error: Throwable)
    }

    private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<Listener>()
    private val inFlight = mutableSetOf<Long>()

    fun addListener(l: Listener) { listeners.add(l) }
    fun removeListener(l: Listener) { listeners.remove(l) }

    fun pendingDir(context: Context): File =
        File(context.filesDir, "pending").apply { mkdirs() }

    fun tempFileFor(context: Context, photoId: Long): File =
        File(pendingDir(context), "$photoId.jpg")

    fun enqueue(context: Context, photoId: Long) {
        val app = context.applicationContext
        synchronized(inFlight) { if (!inFlight.add(photoId)) return }
        scope.launch {
            try {
                saveNow(app, photoId)
            } finally {
                synchronized(inFlight) { inFlight.remove(photoId) }
            }
        }
    }

    private fun saveNow(context: Context, photoId: Long) {
        val db = Db.get(context)
        val photo = db.photo(photoId) ?: return
        if (photo.status == Status.SAVED) return
        val temp = photo.tempPath?.let { File(it) }
        // Finish a crop that a crash interrupted.
        if (temp != null && !temp.exists()) runCatching { Cropper.applyIfPending(temp) }
        if (temp == null || !temp.exists() || temp.length() == 0L) {
            // A capture may still be running for a very recent row; leave it alone.
            if (System.currentTimeMillis() - photo.createdAt < 30_000) return
            // Nothing was captured for this number (crash before the camera finished). Free the number.
            db.removePhoto(photo)
            return
        }
        val session = db.session(photo.sessionId) ?: run { db.removePhoto(photo); return }
        // Keep only the frame area. If cropping itself fails, save the full photo rather than lose it.
        try {
            Cropper.applyIfPending(temp)
        } catch (e: Throwable) {
            if (temp.exists()) Cropper.discard(temp)
        }
        try {
            val uri = Storage.save(context, temp, session, photo.name)
            db.markSaved(photo, uri.toString())
            Thumbs.forget(uri.toString()) // a retake can reuse the same file address
            temp.delete()
            Cropper.discard(temp)
            val saved = db.photo(photo.id) ?: photo
            main.post { listeners.toList().forEach { it.onSaved(saved) } }
        } catch (e: Throwable) {
            db.markFailed(photo.id)
            main.post { listeners.toList().forEach { it.onFailed(photo, e) } }
        }
    }

    /** Retries every photo that has not reached its destination yet (after a crash or USB reconnect). */
    fun retryAll(context: Context) {
        Db.get(context).unsaved().forEach { enqueue(context, it.id) }
    }
}
