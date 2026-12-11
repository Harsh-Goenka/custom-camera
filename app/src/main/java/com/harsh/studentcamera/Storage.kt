package com.harsh.studentcamera

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32

data class DestState(val usb: Boolean, val ready: Boolean, val freeBytes: Long)

/**
 * Writes finished photos to the USB pendrive (a folder picked with the system picker)
 * or to the phone's Pictures folder. Every write is read back and checked before it counts.
 */
object Storage {

    private const val PHONE_DIR = "StudentCamera"

    fun save(context: Context, temp: File, session: Session, name: String): Uri {
        val prefs = Prefs(context)
        return if (prefs.useUsb) saveToUsb(context, temp, session, name, prefs.usbTreeUri!!)
        else saveToPhone(context, temp, session, name)
    }

    // ---------- USB (Storage Access Framework) ----------

    private fun saveToUsb(context: Context, temp: File, session: Session, name: String, tree: Uri): Uri {
        val root = DocumentFile.fromTreeUri(context, tree) ?: throw IOException("USB folder not found")
        if (!root.exists() || !root.canWrite()) throw IOException("USB not connected")
        val folder = root.findFile(session.folder)?.takeIf { it.isDirectory }
            ?: root.createDirectory(session.folder)
            ?: throw IOException("Could not create folder on USB")

        // A retake replaces the file with the same name.
        folder.findFile(name)?.delete()

        val base = name.removeSuffix(".jpg")
        val doc = folder.createFile("image/jpeg", base) ?: throw IOException("Could not create file on USB")
        if (doc.name != null && doc.name != name) doc.renameTo(name)

        val resolver = context.contentResolver
        resolver.openOutputStream(doc.uri, "w")?.use { out ->
            temp.inputStream().use { it.copyTo(out, 256 * 1024) }
            out.flush()
        } ?: throw IOException("Could not open USB file")

        verify(temp, resolver.openInputStream(doc.uri))
        return doc.uri
    }

    // ---------- Phone storage ----------

    private fun saveToPhone(context: Context, temp: File, session: Session, name: String): Uri {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val relPath = "${Environment.DIRECTORY_PICTURES}/$PHONE_DIR/${session.folder}/"
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

            // Remove an older file with the same name (retake). Only files this app made are visible.
            resolver.query(
                collection, arrayOf(MediaStore.Images.Media._ID),
                "${MediaStore.Images.Media.RELATIVE_PATH}=? AND ${MediaStore.Images.Media.DISPLAY_NAME}=?",
                arrayOf(relPath, name), null
            )?.use { c ->
                while (c.moveToNext()) {
                    val old = Uri.withAppendedPath(collection, c.getLong(0).toString())
                    runCatching { resolver.delete(old, null, null) }
                }
            }

            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, relPath)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: throw IOException("Could not create photo")
            try {
                resolver.openOutputStream(uri, "w")?.use { out ->
                    temp.inputStream().use { it.copyTo(out, 256 * 1024) }
                } ?: throw IOException("Could not open photo")
                verify(temp, resolver.openInputStream(uri))
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            uri
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "$PHONE_DIR/${session.folder}")
            if (!dir.exists() && !dir.mkdirs()) throw IOException("Could not create folder")
            val out = File(dir, name)
            temp.copyTo(out, overwrite = true)
            verify(temp, out.inputStream())
            MediaScannerConnection.scanFile(context, arrayOf(out.absolutePath), arrayOf("image/jpeg"), null)
            Uri.fromFile(out)
        }
    }

    // ---------- shared ----------

    private fun crc(input: InputStream): Pair<Long, Long> {
        val crc = CRC32()
        var size = 0L
        val buf = ByteArray(256 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            crc.update(buf, 0, n)
            size += n
        }
        return crc.value to size
    }

    private fun verify(temp: File, written: InputStream?) {
        written ?: throw IOException("Could not read back photo")
        val a = temp.inputStream().use { crc(it) }
        val b = written.use { crc(it) }
        if (a != b) throw IOException("Photo check failed")
    }

    fun delete(context: Context, uriString: String?) {
        if (uriString.isNullOrEmpty()) return
        val uri = Uri.parse(uriString)
        runCatching {
            when {
                uri.scheme == "file" -> File(uri.path ?: return).delete()
                DocumentsContract.isDocumentUri(context, uri) -> DocumentsContract.deleteDocument(context.contentResolver, uri)
                else -> context.contentResolver.delete(uri, null, null)
            }
        }
    }

    /** Where photos go right now, whether it is writable, and free space. */
    fun state(context: Context): DestState {
        val prefs = Prefs(context)
        if (prefs.useUsb) {
            val tree = prefs.usbTreeUri!!
            val root = runCatching { DocumentFile.fromTreeUri(context, tree) }.getOrNull()
            val ready = runCatching { root != null && root.exists() && root.canWrite() }.getOrDefault(false)
            return DestState(true, ready, if (ready) usbFree(context, tree) else -1L)
        }
        val free = runCatching {
            StatFs(Environment.getExternalStorageDirectory().path).availableBytes
        }.getOrDefault(-1L)
        return DestState(false, true, free)
    }

    private fun usbFree(context: Context, tree: Uri): Long = runCatching {
        val docId = DocumentsContract.getTreeDocumentId(tree)
        val rootId = docId.substringBefore(':')
        val roots = DocumentsContract.buildRootsUri(tree.authority)
        context.contentResolver.query(
            roots,
            arrayOf(DocumentsContract.Root.COLUMN_ROOT_ID, DocumentsContract.Root.COLUMN_AVAILABLE_BYTES),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(0) == rootId && !c.isNull(1)) return@runCatching c.getLong(1)
            }
            -1L
        } ?: -1L
    }.getOrDefault(-1L)

    /** Human label for the current destination, e.g. "USB · 14.2 GB free". */
    fun label(state: DestState): String {
        val where = if (state.usb) "USB" else "Phone"
        return when {
            !state.ready -> "$where not connected"
            state.freeBytes >= 0 -> "${Naming.formatBytes(state.freeBytes)} free"
            else -> where
        }
    }
}
