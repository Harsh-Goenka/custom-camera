package com.harsh.studentcamera

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * List / Index pattern (grid view of the session's photos).
 * Tap = pick one photo (Delete / Retake). Long-press = select several, then Delete.
 */
class GalleryActivity : AppCompatActivity() {

    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private lateinit var grid: RecyclerView
    private lateinit var bar: View
    private lateinit var selectedLabel: TextView
    private lateinit var selectedName: TextView
    private lateinit var retakeButton: View
    private lateinit var deleteButton: TextView
    private lateinit var selectAll: View
    private lateinit var cancelSelect: View
    private lateinit var status: TextView
    private lateinit var tip: View

    private val adapter = PhotoAdapter()
    private var photos: List<Photo> = emptyList()
    private val selected = linkedSetOf<Long>()
    private var multiSelect = false
    private var busy = false

    private val backInSelect = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = exitMultiSelect()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gallery)
        db = Db.get(this)
        prefs = Prefs(this)
        grid = findViewById(R.id.grid)
        bar = findViewById(R.id.selectionBar)
        selectedLabel = findViewById(R.id.selectedLabel)
        selectedName = findViewById(R.id.selectedName)
        retakeButton = findViewById(R.id.retakeButton)
        deleteButton = findViewById(R.id.deleteButton)
        selectAll = findViewById(R.id.selectAll)
        cancelSelect = findViewById(R.id.cancelSelect)
        status = findViewById(R.id.status)
        tip = findViewById(R.id.tip)

        grid.layoutManager = GridLayoutManager(this, 3)
        grid.adapter = adapter
        grid.setHasFixedSize(true)
        grid.itemAnimator = null
        onBackPressedDispatcher.addCallback(this, backInSelect)

        findViewById<View>(R.id.back).setOnClickListener { finish() }
        deleteButton.setOnClickListener { deleteSelected() }
        selectAll.setOnClickListener {
            if (selected.size == photos.size) selected.clear() else photos.forEach { selected.add(it.id) }
            adapter.notifyDataSetChanged()
            updateBar()
        }
        cancelSelect.setOnClickListener { exitMultiSelect() }
        retakeButton.setOnClickListener {
            val p = selectedPhotos().singleOrNull() ?: return@setOnClickListener
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_RETAKE, p.number)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun selectedPhotos() = photos.filter { it.id in selected }

    private fun load() {
        lifecycleScope.launch {
            val (s, list, failed) = withContext(Dispatchers.IO) {
                val s = db.session(prefs.activeSessionId)
                Triple(s, s?.let { db.savedPhotos(it.id) } ?: emptyList(), s?.let { db.failedCount(it.id) } ?: 0)
            }
            photos = list
            findViewById<TextView>(R.id.subtitle).text =
                if (s == null) "No session" else "${s.title} · ${list.size} photos"
            if (failed > 0) {
                status.text = "$failed waiting"
                status.setTextColor(ContextCompat.getColor(this@GalleryActivity, R.color.danger))
            } else {
                status.text = "All saved"
                status.setTextColor(ContextCompat.getColor(this@GalleryActivity, R.color.text_secondary))
            }
            val ids = list.map { it.id }.toSet()
            selected.retainAll(ids)
            if (!multiSelect && selected.isEmpty()) list.firstOrNull()?.let { selected.add(it.id) }
            if (multiSelect && list.isEmpty()) multiSelect = false
            adapter.notifyDataSetChanged()
            findViewById<View>(R.id.empty).visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            tip.visibility = if (list.size > 1 && !multiSelect) View.VISIBLE else View.GONE
            updateBar()
        }
    }

    private fun enterMultiSelect(first: Photo) {
        multiSelect = true
        selected.clear()
        selected.add(first.id)
        adapter.notifyDataSetChanged()
        updateBar()
    }

    private fun exitMultiSelect() {
        multiSelect = false
        val keep = selected.firstOrNull()
        selected.clear()
        (keep ?: photos.firstOrNull()?.id)?.let { selected.add(it) }
        adapter.notifyDataSetChanged()
        updateBar()
    }

    private fun updateBar() {
        backInSelect.isEnabled = multiSelect
        selectAll.visibility = if (multiSelect) View.VISIBLE else View.GONE
        cancelSelect.visibility = if (multiSelect) View.VISIBLE else View.GONE
        status.visibility = if (multiSelect) View.GONE else View.VISIBLE
        tip.visibility = if (photos.size > 1 && !multiSelect) View.VISIBLE else View.GONE
        (selectAll as TextView).text = if (photos.isNotEmpty() && selected.size == photos.size) "Clear" else "Select all"

        val sel = selectedPhotos()
        bar.visibility = if (sel.isEmpty()) View.GONE else View.VISIBLE
        if (sel.size == 1) {
            selectedLabel.text = "Selected"
            selectedName.text = sel[0].name
            retakeButton.visibility = View.VISIBLE
            deleteButton.text = "Delete"
        } else {
            selectedLabel.text = "Selected"
            selectedName.text = "${sel.size} photos"
            retakeButton.visibility = View.GONE
            deleteButton.text = "Delete ${sel.size}"
        }
    }

    private fun deleteSelected() {
        if (busy) return
        // Highest numbers first, so deleting the latest photos frees their numbers for reuse.
        val list = selectedPhotos().sortedByDescending { it.number }
        if (list.isEmpty()) return
        val title = if (list.size == 1) "Delete ${list[0].name}?" else "Delete ${list.size} photos?"
        val names = list.take(6).joinToString(", ") { it.name } + if (list.size > 6) " and ${list.size - 6} more" else ""
        confirm(title, "$names will be deleted from storage. This can't be undone.", "Delete") {
            busy = true
            deleteButton.isEnabled = false
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    list.forEach { p ->
                        Storage.delete(this@GalleryActivity, p.uri)
                        Thumbs.forget(p.uri)
                        db.removePhoto(p)
                    }
                }
                busy = false
                deleteButton.isEnabled = true
                toast(if (list.size == 1) "Deleted ${list[0].name}" else "Deleted ${list.size} photos")
                selected.clear()
                multiSelect = false
                load()
            }
        }
    }

    private inner class PhotoAdapter : RecyclerView.Adapter<PhotoAdapter.Holder>() {

        inner class Holder(v: View) : RecyclerView.ViewHolder(v) {
            val tile: View = v.findViewById(R.id.tile)
            val image: ImageView = v.findViewById(R.id.image)
            val ring: View = v.findViewById(R.id.selected)
            val name: TextView = v.findViewById(R.id.name)
            var boundUri: String? = null
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_photo, parent, false)
            val h = Holder(v)
            // Tile follows the frame shape (e.g. 35 × 45 mm).
            val cellW = (parent.width / 3) - dp(8)
            if (cellW > 0) {
                val ratio = prefs.frameHeightMm / prefs.frameWidthMm.coerceAtLeast(1f)
                h.tile.layoutParams = h.tile.layoutParams.apply { height = (cellW * ratio).toInt() }
            }
            return h
        }

        override fun getItemCount() = photos.size

        override fun onBindViewHolder(h: Holder, position: Int) {
            val p = photos[position]
            val isSel = p.id in selected
            h.name.text = p.name.removeSuffix(".jpg")
            h.itemView.contentDescription = if (isSel) "${p.name}, selected" else p.name
            h.ring.visibility = if (isSel) View.VISIBLE else View.GONE
            h.image.alpha = if (multiSelect && !isSel) 0.55f else 1f
            h.itemView.setOnClickListener {
                if (multiSelect) {
                    if (!selected.remove(p.id)) selected.add(p.id)
                    if (selected.isEmpty()) exitMultiSelect()
                } else {
                    selected.clear()
                    selected.add(p.id)
                }
                notifyDataSetChanged()
                updateBar()
            }
            h.itemView.setOnLongClickListener {
                if (!multiSelect) enterMultiSelect(p) else {
                    if (!selected.remove(p.id)) selected.add(p.id)
                    notifyDataSetChanged()
                    updateBar()
                }
                true
            }
            val uri = p.uri
            h.boundUri = uri
            if (uri == null) { h.image.setImageDrawable(null); return }
            val size = dp(120)
            val cached = Thumbs.cached(uri, size)
            if (cached != null) {
                h.image.setImageBitmap(cached)
            } else {
                h.image.setImageDrawable(null)
                lifecycleScope.launch {
                    val bmp = withContext(Dispatchers.IO) { Thumbs.load(this@GalleryActivity, uri, size) }
                    if (h.boundUri == uri && bmp != null) h.image.setImageBitmap(bmp)
                }
            }
        }
    }
}
