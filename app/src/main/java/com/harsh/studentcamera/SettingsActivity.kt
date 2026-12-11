package com.harsh.studentcamera

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.RadioButton
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var db: Db
    private lateinit var prefix: EditText
    private lateinit var nextNumber: EditText
    private lateinit var frameW: EditText
    private lateinit var frameH: EditText
    private lateinit var targetUsb: RadioButton
    private lateinit var targetPhone: RadioButton
    private lateinit var destInfo: TextView
    private lateinit var namesExample: TextView
    private var session: Session? = null
    private var loading = true

    private val pickUsb = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) {
            if (prefs.usbTreeUri == null) {
                prefs.saveTarget = "phone"
                targetPhone.isChecked = true
            }
            return@registerForActivityResult
        }
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
        prefs.usbTreeUri = uri
        prefs.saveTarget = "usb"
        targetUsb.isChecked = true
        toast("USB folder set")
        SaveManager.retryAll(this)
        refreshDest()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        prefs = Prefs(this)
        db = Db.get(this)

        prefix = findViewById(R.id.prefix)
        nextNumber = findViewById(R.id.nextNumber)
        frameW = findViewById(R.id.frameW)
        frameH = findViewById(R.id.frameH)
        targetUsb = findViewById(R.id.targetUsb)
        targetPhone = findViewById(R.id.targetPhone)
        destInfo = findViewById(R.id.destInfo)
        namesExample = findViewById(R.id.namesExample)

        findViewById<View>(R.id.back).setOnClickListener { finish() }
        findViewById<View>(R.id.chooseUsb).setOnClickListener { pickUsb.launch(null) }

        fun fmt(v: Float) = if (v % 1f == 0f) v.toInt().toString() else String.format(Locale.US, "%.1f", v)
        frameW.setText(fmt(prefs.frameWidthMm))
        frameH.setText(fmt(prefs.frameHeightMm))

        if (prefs.useUsb) targetUsb.isChecked = true else targetPhone.isChecked = true
        targetUsb.setOnCheckedChangeListener { _, checked ->
            if (!checked || loading) return@setOnCheckedChangeListener
            if (prefs.usbTreeUri == null) pickUsb.launch(null)
            else { prefs.saveTarget = "usb"; SaveManager.retryAll(this); refreshDest() }
        }
        targetPhone.setOnCheckedChangeListener { _, checked ->
            if (!checked || loading) return@setOnCheckedChangeListener
            prefs.saveTarget = "phone"
            SaveManager.retryAll(this)
            refreshDest()
        }

        bindSwitch(R.id.crop, prefs.cropToFrame) { prefs.cropToFrame = it }
        val secsView = findViewById<TextView>(R.id.reviewSeconds)
        val timeRow = findViewById<View>(R.id.reviewTimeRow)
        fun showSecs() {
            secsView.text = "${prefs.reviewSeconds} s"
            timeRow.alpha = if (prefs.reviewEnabled) 1f else 0.4f
            findViewById<View>(R.id.reviewLess).isEnabled = prefs.reviewEnabled && prefs.reviewSeconds > 1
            findViewById<View>(R.id.reviewMore).isEnabled = prefs.reviewEnabled && prefs.reviewSeconds < 5
        }
        bindSwitch(R.id.review, prefs.reviewEnabled) { prefs.reviewEnabled = it; showSecs() }
        findViewById<View>(R.id.reviewLess).setOnClickListener { prefs.reviewSeconds -= 1; showSecs() }
        findViewById<View>(R.id.reviewMore).setOnClickListener { prefs.reviewSeconds += 1; showSecs() }
        showSecs()
        bindSwitch(R.id.hdr, prefs.hdr) { prefs.hdr = it }
        bindSwitch(R.id.grid, prefs.grid) { prefs.grid = it }
        bindSwitch(R.id.sound, prefs.shutterSound) { prefs.shutterSound = it }

        findViewById<TextView>(R.id.version).text = "Student Camera ${BuildConfig.VERSION_NAME}"

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = updateExample()
        }
        prefix.addTextChangedListener(watcher)
        nextNumber.addTextChangedListener(watcher)

        lifecycleScope.launch {
            session = withContext(Dispatchers.IO) { db.session(prefs.activeSessionId) }
            val s = session
            val visible = if (s != null) View.VISIBLE else View.GONE
            listOf(R.id.namesLabel, R.id.namesCard, R.id.namesExample).forEach { findViewById<View>(it).visibility = visible }
            if (s != null) {
                prefix.setText(s.prefix)
                nextNumber.setText(s.nextNumber.toString())
            }
            loading = false
            updateExample()
        }
        refreshDest()
    }

    private fun bindSwitch(id: Int, value: Boolean, set: (Boolean) -> Unit) {
        val sw = findViewById<SwitchCompat>(id)
        sw.isChecked = value
        sw.setOnCheckedChangeListener { _, checked -> set(checked) }
    }

    private fun updateExample() {
        val p = Naming.cleanPrefix(prefix.text.toString()).ifEmpty { "P" }
        val n = nextNumber.text.toString().toIntOrNull() ?: 1
        namesExample.text = "Next photos: ${Naming.fileName(p, n)}, ${Naming.fileName(p, n + 1)}, ${Naming.fileName(p, n + 2)}"
    }

    private fun refreshDest() {
        lifecycleScope.launch {
            val state = withContext(Dispatchers.IO) { Storage.state(this@SettingsActivity) }
            destInfo.text = when {
                state.usb && state.ready -> "Saving to USB · ${Storage.label(state)}"
                state.usb -> "USB not found. Plug it in, then choose its folder again."
                else -> "Pictures/StudentCamera · ${Storage.label(state)}"
            }
        }
    }

    override fun onPause() {
        super.onPause()
        save()
    }

    private fun save() {
        prefs.frameWidthMm = frameW.text.toString().toFloatOrNull()?.takeIf { it in 5f..500f } ?: prefs.frameWidthMm
        prefs.frameHeightMm = frameH.text.toString().toFloatOrNull()?.takeIf { it in 5f..500f } ?: prefs.frameHeightMm

        val s = session ?: return
        val p = Naming.cleanPrefix(prefix.text.toString()).ifEmpty { s.prefix }
        val n = nextNumber.text.toString().toIntOrNull() ?: s.nextNumber
        if (p != s.prefix || n != s.nextNumber) {
            db.updateSession(s.id, p, n)
            session = s.copy(prefix = p, nextNumber = n)
        }
    }
}
