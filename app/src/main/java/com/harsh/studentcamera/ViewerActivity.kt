package com.harsh.studentcamera

import android.content.Intent
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Detail / Record pattern: one photo full screen.
 * Swipe left/right for the next photo, tap to hide the bars, double-tap to zoom 2×.
 */
class ViewerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PHOTO_ID = "photo_id"
    }

    private lateinit var db: Db
    private lateinit var prefs: Prefs
    private lateinit var pager: RecyclerView
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var nameView: TextView
    private lateinit var positionView: TextView
    private lateinit var infoView: TextView
    private lateinit var topBar: View
    private lateinit var bottomBar: View

    private var photos: List<Photo> = emptyList()
    private var current = 0
    private var barsVisible = true
    private val timeFmt = SimpleDateFormat("d MMM, h:mm a", Locale.US)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_viewer)
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        db = Db.get(this)
        prefs = Prefs(this)

        pager = findViewById(R.id.pager)
        nameView = findViewById(R.id.name)
        positionView = findViewById(R.id.position)
        infoView = findViewById(R.id.info)
        topBar = findViewById(R.id.topBar)
        bottomBar = findViewById(R.id.bottomBar)

        layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        pager.layoutManager = layoutManager
        pager.adapter = PageAdapter()
        pager.setHasFixedSize(true)
        PagerSnapHelper().attachToRecyclerView(pager)
        pager.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    val pos = layoutManager.findFirstCompletelyVisibleItemPosition()
                    if (pos >= 0 && pos != current) { current = pos; updateBars() }
                }
            }
        })

        findViewById<View>(R.id.back).setOnClickListener { finish() }
        findViewById<View>(R.id.deleteButton).setOnClickListener { deleteCurrent() }
        findViewById<View>(R.id.retakeButton).setOnClickListener {
            val p = photos.getOrNull(current) ?: return@setOnClickListener
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_RETAKE, p.number)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            finish()
        }

        load(intent.getLongExtra(EXTRA_PHOTO_ID, -1L))
    }

    private fun load(focusId: Long) {
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { db.savedPhotos(prefs.activeSessionId) }
            photos = list
            if (list.isEmpty()) { finish(); return@launch }
            current = list.indexOfFirst { it.id == focusId }.coerceAtLeast(0)
                .coerceAtMost(list.size - 1)
            pager.adapter?.notifyDataSetChanged()
            layoutManager.scrollToPosition(current)
            updateBars()
        }
    }

    private fun updateBars() {
        val p = photos.getOrNull(current) ?: return
        nameView.text = p.name
        positionView.text = "${current + 1} of ${photos.size}"
        infoView.text = "Taken ${timeFmt.format(Date(p.createdAt))}"
    }

    private fun toggleBars() {
        barsVisible = !barsVisible
        val v = if (barsVisible) View.VISIBLE else View.GONE
        topBar.visibility = v
        bottomBar.visibility = v
    }

    private fun deleteCurrent() {
        val p = photos.getOrNull(current) ?: return
        confirm("Delete ${p.name}?", "The photo is deleted from storage. You can retake it later with the same number.", "Delete") {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    Storage.delete(this@ViewerActivity, p.uri)
                    Thumbs.forget(p.uri)
                    db.removePhoto(p)
                }
                toast("Deleted ${p.name}")
                val next = photos.getOrNull(current + 1) ?: photos.getOrNull(current - 1)
                if (next == null) finish() else load(next.id)
            }
        }
    }

    private inner class PageAdapter : RecyclerView.Adapter<PageAdapter.Holder>() {

        inner class Holder(val image: ImageView) : RecyclerView.ViewHolder(image) {
            var boundUri: String? = null
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val image = ImageView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(android.graphics.Color.BLACK)
            }
            val h = Holder(image)
            val gestures = GestureDetector(parent.context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean { toggleBars(); return true }
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    val zoomed = image.scaleX > 1.01f
                    image.pivotX = e.x
                    image.pivotY = e.y
                    image.animate().scaleX(if (zoomed) 1f else 2f).scaleY(if (zoomed) 1f else 2f).setDuration(150).start()
                    return true
                }
                override fun onDown(e: MotionEvent) = true
            })
            image.setOnTouchListener { v, ev ->
                gestures.onTouchEvent(ev)
                if (ev.action == MotionEvent.ACTION_UP) v.performClick()
                // While zoomed in, keep the swipe for looking around inside the photo.
                if (image.scaleX > 1.01f && ev.action == MotionEvent.ACTION_MOVE && ev.historySize > 0) {
                    v.parent.requestDisallowInterceptTouchEvent(true)
                    image.translationX += ev.x - ev.getHistoricalX(0)
                    image.translationY += ev.y - ev.getHistoricalY(0)
                }
                true
            }
            return h
        }

        override fun getItemCount() = photos.size

        override fun onBindViewHolder(h: Holder, position: Int) {
            val p = photos[position]
            h.image.scaleX = 1f; h.image.scaleY = 1f
            h.image.translationX = 0f; h.image.translationY = 0f
            h.image.contentDescription = p.name
            h.image.setImageDrawable(null)
            val uri = p.uri ?: return
            h.boundUri = uri
            val size = maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
            lifecycleScope.launch {
                val bmp = withContext(Dispatchers.IO) { Thumbs.loadLarge(this@ViewerActivity, uri, size) }
                if (h.boundUri == uri && bmp != null) h.image.setImageBitmap(bmp)
            }
        }
    }
}
