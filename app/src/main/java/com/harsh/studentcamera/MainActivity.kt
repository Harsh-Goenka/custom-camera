package com.harsh.studentcamera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaActionSound
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), SaveManager.Listener {

    companion object {
        const val EXTRA_RETAKE = "retake_number"
    }

    private lateinit var prefs: Prefs
    private lateinit var db: Db

    private lateinit var preview: PreviewView
    private lateinit var overlay: FrameOverlayView
    private lateinit var flashCover: View
    private lateinit var sessionTitle: TextView
    private lateinit var sessionSubtitle: TextView
    private lateinit var flashButton: ImageButton
    private lateinit var zoomButton: TextView
    private lateinit var banner: LinearLayout
    private lateinit var bannerText: TextView
    private lateinit var lastLabel: TextView
    private lateinit var lastName: TextView
    private lateinit var nextName: TextView
    private lateinit var destIcon: ImageView
    private lateinit var destText: TextView
    private lateinit var galleryThumb: ImageView
    private lateinit var galleryIcon: ImageView
    private lateinit var shutter: ImageButton
    private lateinit var reviewBox: View
    private lateinit var reviewImage: ImageView
    private lateinit var reviewName: TextView
    private val uiHandler = Handler(Looper.getMainLooper())
    private val hideReview = Runnable { closeReview() }

    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private val captureExecutor = Executors.newSingleThreadExecutor()
    private val sound = MediaActionSound()

    private var session: Session? = null
    private var retakeNumber: Int? = null
    private var savingName: String? = null
    private var boundHdr: Boolean? = null
    private var zoomRatio = 1f
    private var lastShot = 0L

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result[Manifest.permission.CAMERA] == true) startCamera()
            else {
                lastLabel.text = "Camera permission needed"
                toast("Allow camera access in Settings to take photos")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        db = Db.get(this)

        preview = findViewById(R.id.preview)
        overlay = findViewById(R.id.overlay)
        flashCover = findViewById(R.id.flashCover)
        sessionTitle = findViewById(R.id.sessionTitle)
        sessionSubtitle = findViewById(R.id.sessionSubtitle)
        flashButton = findViewById(R.id.flashButton)
        zoomButton = findViewById(R.id.zoomButton)
        banner = findViewById(R.id.banner)
        bannerText = findViewById(R.id.bannerText)
        lastLabel = findViewById(R.id.lastLabel)
        lastName = findViewById(R.id.lastName)
        nextName = findViewById(R.id.nextName)
        destIcon = findViewById(R.id.destIcon)
        destText = findViewById(R.id.destText)
        galleryThumb = findViewById(R.id.galleryThumb)
        galleryIcon = findViewById(R.id.galleryIcon)
        shutter = findViewById(R.id.shutter)
        reviewBox = findViewById(R.id.reviewBox)
        reviewImage = findViewById(R.id.reviewImage)
        reviewName = findViewById(R.id.reviewName)
        reviewBox.setOnClickListener { closeReview() }

        preview.scaleType = PreviewView.ScaleType.FILL_CENTER
        sound.load(MediaActionSound.SHUTTER_CLICK)

        findViewById<View>(R.id.sessionButton).setOnClickListener {
            startActivity(Intent(this, SessionsActivity::class.java))
        }
        findViewById<View>(R.id.settingsButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.galleryButton).setOnClickListener {
            if (session != null) startActivity(Intent(this, GalleryActivity::class.java))
        }
        findViewById<View>(R.id.bannerAction).setOnClickListener {
            banner.visibility = View.GONE
            SaveManager.retryAll(this)
        }
        flashButton.setOnClickListener {
            prefs.flashMode = (prefs.flashMode + 1) % 3
            applyFlash()
            toast(listOf("Flash off", "Flash auto", "Flash on")[prefs.flashMode])
        }
        zoomButton.setOnClickListener { toggleZoom() }
        shutter.setOnClickListener { takePhoto() }
        findViewById<View>(R.id.undoButton).setOnClickListener { undoLast() }

        setupGestures()
        handleIntent(intent)

        // Anything left unsaved from a crash or a pulled USB gets another try at start-up.
        SaveManager.retryAll(this)

        if (hasCameraPermission()) startCamera() else requestPermissions()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val n = intent?.getIntExtra(EXTRA_RETAKE, -1) ?: -1
        retakeNumber = if (n >= 0) n else null
        intent?.removeExtra(EXTRA_RETAKE)
    }

    override fun onResume() {
        super.onResume()
        SaveManager.addListener(this)
        overlay.widthMm = prefs.frameWidthMm
        overlay.heightMm = prefs.frameHeightMm
        overlay.showGrid = prefs.grid
        applyFlash()
        if (cameraProvider != null && boundHdr != prefs.hdr) bindCamera()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        closeReview()
        SaveManager.removeListener(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        captureExecutor.shutdown()
        sound.release()
    }

    // ---------- permissions & camera ----------

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun requestPermissions() {
        val perms = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) perms += Manifest.permission.WRITE_EXTERNAL_STORAGE
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            cameraProvider = future.get()
            bindCamera()
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera() {
        val provider = cameraProvider ?: return
        val wantHdr = prefs.hdr
        boundHdr = wantHdr
        val base = CameraSelector.DEFAULT_BACK_CAMERA

        fun bind(selector: CameraSelector, hdr: Boolean) {
            val ratio = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()
            val previewUse = Preview.Builder()
                .setResolutionSelector(ratio)
                .build()
                .also { it.setSurfaceProvider(preview.surfaceProvider) }
            val capture = ImageCapture.Builder()
                .setResolutionSelector(ratio)
                .setCaptureMode(
                    if (hdr) ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                    else ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                )
                .setJpegQuality(100)
                .setFlashMode(flashModeValue())
                .build()
            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, selector, previewUse, capture)
                imageCapture = capture
                zoomRatio = 1f
                zoomButton.text = "1×"
            } catch (e: Exception) {
                toast("Camera could not start")
            }
        }

        if (!wantHdr) {
            bind(base, false)
            return
        }
        val ext = ExtensionsManager.getInstanceAsync(this, provider)
        ext.addListener({
            val manager = runCatching { ext.get() }.getOrNull()
            if (manager != null && manager.isExtensionAvailable(base, ExtensionMode.HDR)) {
                bind(manager.getExtensionEnabledCameraSelector(base, ExtensionMode.HDR), true)
            } else {
                bind(base, false)
                toast("HDR is not supported on this phone")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun flashModeValue() = when (prefs.flashMode) {
        1 -> ImageCapture.FLASH_MODE_AUTO
        2 -> ImageCapture.FLASH_MODE_ON
        else -> ImageCapture.FLASH_MODE_OFF
    }

    private fun applyFlash() {
        imageCapture?.flashMode = flashModeValue()
        val mode = prefs.flashMode
        flashButton.setImageResource(if (mode == 0) R.drawable.ic_zap_off else R.drawable.ic_zap)
        flashButton.setColorFilter(
            ContextCompat.getColor(this, if (mode == 2) R.color.accent else R.color.text)
        )
        flashButton.contentDescription = listOf("Flash off", "Flash auto", "Flash on")[mode]
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        val scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val cam = camera ?: return false
                val z = cam.cameraInfo.zoomState.value
                val min = z?.minZoomRatio ?: 1f
                val max = z?.maxZoomRatio ?: 8f
                // Track zoom ourselves: reading it back from the camera lags behind the fingers.
                zoomRatio = (zoomRatio * d.scaleFactor).coerceIn(min, max)
                cam.cameraControl.setZoomRatio(zoomRatio)
                showZoom()
                return true
            }
        })
        val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val cam = camera ?: return false
                val point = preview.meteringPointFactory.createPoint(e.x, e.y)
                cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
                return true
            }
        })
        preview.setOnTouchListener { _, ev ->
            scale.onTouchEvent(ev)
            if (!scale.isInProgress) taps.onTouchEvent(ev)
            true
        }
    }

    private fun showZoom() {
        val r = (zoomRatio * 10f).toInt() / 10f
        zoomButton.text = if (r % 1f == 0f) "${r.toInt()}×" else String.format(java.util.Locale.US, "%.1f×", r)
    }

    private fun toggleZoom() {
        val cam = camera ?: return
        val z = cam.cameraInfo.zoomState.value
        val max = z?.maxZoomRatio ?: 2f
        zoomRatio = if (zoomRatio < 1.5f) 2f.coerceAtMost(max) else 1f
        cam.cameraControl.setZoomRatio(zoomRatio)
        showZoom()
    }

    // ---------- capture ----------

    private fun takePhoto() {
        val s = session
        if (s == null) {
            startActivity(Intent(this, SessionsActivity::class.java))
            return
        }
        val capture = imageCapture ?: return
        closeReview()
        // Ignore accidental double taps; otherwise the camera queues shots, so no waiting.
        val now = SystemClock.elapsedRealtime()
        if (now - lastShot < 350) return
        lastShot = now
        val retake = retakeNumber
        if (retake != null) retakeNumber = null
        val spec = if (prefs.cropToFrame && overlay.width > 0 && overlay.height > 0) {
            val b = FrameMath.fit(overlay.width.toFloat(), overlay.height.toFloat(), prefs.frameWidthMm, prefs.frameHeightMm)
            Cropper.Spec(overlay.width.toFloat(), overlay.height.toFloat(), b.left, b.top, b.right, b.bottom)
        } else null

        lifecycleScope.launch {
            val photo = try {
                withContext(Dispatchers.IO) {
                    val p = db.reserve(s.id, retake)
                    val temp = SaveManager.tempFileFor(this@MainActivity, p.id)
                    db.setTempPath(p.id, temp.absolutePath)
                    if (spec != null) Cropper.writeSpec(temp, spec)
                    p to temp
                }
            } catch (e: Exception) {
                toast("Could not start the photo. Try again.")
                refresh()
                return@launch
            }
            val (p, temp) = photo
            if (prefs.shutterSound) sound.play(MediaActionSound.SHUTTER_CLICK)
            blink()
            refresh()
            val opts = ImageCapture.OutputFileOptions.Builder(temp).build()
            capture.takePicture(opts, captureExecutor, object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    // Build the preview before the saver crops and moves the file.
                    val shot = if (prefs.reviewEnabled) {
                        runCatching { Cropper.previewBitmap(temp, spec, 1600) }.getOrNull()
                    } else null
                    SaveManager.enqueue(this@MainActivity, p.id)
                    runOnUiThread {
                        savingName = p.name
                        if (shot != null) showReview(shot, p.name)
                        refresh()
                    }
                }

                override fun onError(e: ImageCaptureException) {
                    db.removePhoto(p)
                    temp.delete()
                    Cropper.discard(temp)
                    runOnUiThread {
                        if (retake != null) retakeNumber = retake
                        toast("Photo not taken. Try again.")
                        refresh()
                    }
                }
            })
        }
    }

    private fun showReview(bmp: android.graphics.Bitmap, name: String) {
        if (isFinishing) return
        reviewImage.setImageBitmap(bmp)
        reviewName.text = name
        reviewBox.visibility = View.VISIBLE
        uiHandler.removeCallbacks(hideReview)
        uiHandler.postDelayed(hideReview, prefs.reviewSeconds * 1000L)
    }

    private fun closeReview() {
        uiHandler.removeCallbacks(hideReview)
        if (reviewBox.visibility == View.VISIBLE) {
            reviewBox.visibility = View.GONE
            reviewImage.setImageDrawable(null)
        }
    }

    private fun blink() {
        flashCover.animate().cancel()
        flashCover.alpha = 0.7f
        flashCover.animate().alpha(0f).setDuration(160).start()
    }

    private fun undoLast() {
        val s = session ?: return
        lifecycleScope.launch {
            val last = withContext(Dispatchers.IO) { db.lastSaved(s.id) }
            if (last == null) {
                toast("Nothing to undo")
                return@launch
            }
            confirm(
                "Delete ${last.name}?",
                "The photo is deleted from storage and its number is used again.",
                "Delete"
            ) {
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        Storage.delete(this@MainActivity, last.uri)
                        Thumbs.forget(last.uri)
                        db.removePhoto(last)
                    }
                    toast("Deleted ${last.name}")
                    refresh()
                }
            }
        }
    }

    // ---------- save events ----------

    override fun onSaved(photo: Photo) {
        if (savingName == photo.name) savingName = null
        refresh()
    }

    override fun onFailed(photo: Photo, error: Throwable) {
        savingName = null
        val where = if (prefs.useUsb) "USB" else "phone"
        bannerText.text = "${photo.name} not saved to $where. It's kept safe on the phone. Check the $where and tap Retry."
        banner.visibility = View.VISIBLE
        refresh()
    }

    // ---------- screen state ----------

    private fun refresh() {
        lifecycleScope.launch {
            val data = withContext(Dispatchers.IO) {
                val s = db.session(prefs.activeSessionId)
                val last = s?.let { db.lastSaved(it.id) }
                val unsaved = s?.let { db.failedCount(it.id) } ?: 0
                val state = Storage.state(this@MainActivity)
                val thumb = last?.uri?.let { Thumbs.load(this@MainActivity, it, dp(52)) }
                Snapshot(s, last, unsaved, state, thumb)
            }
            render(data)
        }
    }

    private data class Snapshot(
        val session: Session?,
        val last: Photo?,
        val unsaved: Int,
        val state: DestState,
        val thumb: android.graphics.Bitmap?,
    )

    private fun render(d: Snapshot) {
        session = d.session
        val s = d.session
        if (s == null) {
            sessionTitle.text = "No session"
            sessionSubtitle.text = "Tap to create one"
            lastLabel.text = "Start here"
            lastName.text = "New session"
            lastName.textSize = 28f
            nextName.text = ""
        } else {
            sessionTitle.text = s.school
            sessionSubtitle.text = if (s.group.isBlank()) "Prefix ${s.prefix}" else s.group
            lastName.textSize = 40f
            val saving = savingName
            if (saving != null) {
                lastLabel.text = "Saving…"
                lastName.text = saving
                lastName.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            } else {
                lastLabel.text = "Last saved"
                lastName.text = d.last?.name ?: "—"
                lastName.setTextColor(ContextCompat.getColor(this, R.color.text))
            }
            val retake = retakeNumber
            nextName.text = if (retake != null) "Retake ${Naming.baseName(s.prefix, retake)}"
            else "Next ${Naming.baseName(s.prefix, s.nextNumber)}"
            nextName.setTextColor(
                ContextCompat.getColor(this, if (retake != null) R.color.accent else R.color.text_secondary)
            )
        }

        destIcon.setImageResource(if (d.state.usb) R.drawable.ic_usb else R.drawable.ic_smartphone)
        destIcon.setColorFilter(ContextCompat.getColor(this, if (d.state.ready) R.color.ok else R.color.danger))
        destText.text = Storage.label(d.state)

        if (d.thumb != null) {
            galleryThumb.setImageBitmap(d.thumb)
            galleryThumb.visibility = View.VISIBLE
            galleryIcon.visibility = View.GONE
        } else {
            galleryThumb.visibility = View.GONE
            galleryIcon.visibility = View.VISIBLE
        }

        if (d.unsaved > 0 && savingName == null && banner.visibility != View.VISIBLE) {
            bannerText.text = "${d.unsaved} photo(s) waiting to be saved. Check the ${if (d.state.usb) "USB" else "phone"} and tap Retry."
            banner.visibility = View.VISIBLE
        }
        if (d.unsaved == 0) banner.visibility = View.GONE
    }
}
