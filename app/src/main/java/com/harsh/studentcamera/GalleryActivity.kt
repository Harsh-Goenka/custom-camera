package com.harsh.studentcamera

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GalleryActivity : AppCompatActivity() {

    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private lateinit var grid: RecyclerView
    private lateinit var bar: View
    private lateinit var selectedName: TextView
    private val adapter = PhotoAdapter()
    private var session: Session? = null
    private var selected: Photo? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gallery)
        db = Db.get(this)
        prefs = Prefs(this)
        grid = findViewById(R.id.grid)
        bar = findViewById(R.id.selectionBar)
        selectedName = findViewById(R.id.selectedName)

        grid.layoutManager = GridLayoutManager(this, 3)
        grid.adapter = adapter

        findViewById<View>(R.id.back).setOnClickListener { finish() }
        findViewById<View>(R.id.deleteButton).setOnClickListener { deleteSelected() }
        findViewById<View>(R.id.retakeButton).setOnClickListener {
            val p = selected ?: return@setOnClickListener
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

    private fun load() {
        lifecycleScope.launch {
            val (s, photos, failed) = withContext(Dispatchers.IO) {
                val s = db.session(prefs.activeSessionId)
                Triple(s, s?.let { db.savedPhotos(it.id) } ?: emptyList(), s?.let { db.failedCount(it.id) } ?: 0)
            }
            session = s
            findViewById<TextView>(R.id.subtitle).text =
                if (s == null) "No session" else "${s.title} · ${photos.size} photos"
            val status = findViewById<TextView>(R.id.status)
            if (failed > 0) {
                status.text = "$failed waiting"
                status.setTextColor(ContextCompat.getColor(this@GalleryActivity, R.color.danger))
            } else {
                status.text = "All saved"
                status.setTextColor(ContextCompat.getColor(this@GalleryActivity, R.color.text_secondary))
            }
            if (selected == null || photos.none { it.id == selected?.id }) selected = photos.firstOrNull()
            adapter.submit(photos)
            findViewById<View>(R.id.empty).visibility = if (photos.isEmpty()) View.VISIBLE else View.GONE
            updateBar()
        }
    }

    private fun updateBar() {
        val p = selected
        bar.visibility = if (p == null) View.GONE else View.VISIBLE
        selectedName.text = p?.name ?: ""
    }

    private fun deleteSelected() {
        val p = selected ?: return
        confirm("Delete ${p.name}?", "The photo is deleted from storage. You can retake it later with the same number.", "Delete") {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    Storage.delete(this@GalleryActivity, p.uri)
                    Thumbs.forget(p.uri)
                    db.removePhoto(p)
                }
                selected = null
                toast("Deleted ${p.name}")
                load()
            }
        }
    }

    private inner class PhotoAdapter : RecyclerView.Adapter<PhotoAdapter.Holder>() {
        private var items: List<Photo> = emptyList()

        fun submit(list: List<Photo>) {
            items = list
            notifyDataSetChanged()
        }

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

        override fun getItemCount() = items.size

        override fun onBindViewHolder(h: Holder, position: Int) {
            val p = items[position]
            h.name.text = p.name.removeSuffix(".jpg")
            h.itemView.contentDescription = p.name
            h.ring.visibility = if (p.id == selected?.id) View.VISIBLE else View.GONE
            h.itemView.setOnClickListener {
                selected = p
                notifyDataSetChanged()
                updateBar()
            }
            val uri = p.uri
            h.boundUri = uri
            h.image.setImageDrawable(null)
            if (uri != null) {
                val size = dp(120)
                val cached = Thumbs.cached(uri, size)
                if (cached != null) h.image.setImageBitmap(cached)
                else lifecycleScope.launch {
                    val bmp = withContext(Dispatchers.IO) { Thumbs.load(this@GalleryActivity, uri, size) }
                    if (h.boundUri == uri && bmp != null) h.image.setImageBitmap(bmp)
                }
            }
        }
    }
}
