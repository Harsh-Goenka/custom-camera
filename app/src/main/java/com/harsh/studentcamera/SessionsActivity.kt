package com.harsh.studentcamera

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SessionsActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var db: Db
    private val dateFmt = SimpleDateFormat("d MMM", Locale.US)
    private val timeFmt = SimpleDateFormat("d MMM, h:mm a", Locale.US)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sessions)
        prefs = Prefs(this)
        db = Db.get(this)
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        findViewById<View>(R.id.newSession).setOnClickListener { showNewSession() }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        lifecycleScope.launch {
            val all = withContext(Dispatchers.IO) { db.sessions() }
            render(all)
            if (all.isEmpty()) showNewSession()
        }
    }

    private fun range(s: Session): String {
        val a = s.firstNumber
        val b = s.lastNumber
        return when {
            a == null || b == null -> "—"
            a == b -> "${s.prefix}$a"
            else -> "${s.prefix}$a–${s.prefix}$b"
        }
    }

    private fun render(all: List<Session>) {
        val active = all.firstOrNull { it.id == prefs.activeSessionId }
        val others = all.filter { it.id != prefs.activeSessionId }

        val activeViews = listOf(R.id.activeLabel, R.id.activeCard)
        activeViews.forEach { findViewById<View>(it).visibility = if (active != null) View.VISIBLE else View.GONE }
        if (active != null) {
            findViewById<TextView>(R.id.activeTitle).text = active.title
            findViewById<TextView>(R.id.activeMeta).text =
                "Prefix ${active.prefix} · Started ${timeFmt.format(Date(active.createdAt))}"
            findViewById<TextView>(R.id.activeCount).text = String.format(Locale.US, "%,d", active.savedCount)
            findViewById<TextView>(R.id.activeRange).text = range(active)
        }

        val list = findViewById<LinearLayout>(R.id.previousList)
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)
        for (s in others) {
            val row = inflater.inflate(R.layout.item_session, list, false)
            row.findViewById<TextView>(R.id.name).text = s.school
            val group = if (s.group.isBlank()) "" else "${s.group} · "
            row.findViewById<TextView>(R.id.meta).text = "$group${dateFmt.format(Date(s.createdAt))}"
            row.findViewById<TextView>(R.id.count).text = String.format(Locale.US, "%,d", s.savedCount)
            row.contentDescription = "${s.title}, ${s.savedCount} photos. Tap to switch."
            row.setOnClickListener {
                prefs.activeSessionId = s.id
                toast("Switched to ${s.title}")
                finish()
            }
            row.setOnLongClickListener {
                confirm(
                    "Remove ${s.title}?",
                    "It's removed from this list. The photos already saved on the USB or phone are not deleted.",
                    "Remove"
                ) {
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) { db.deleteSessionRecord(s.id) }
                        load()
                    }
                }
                true
            }
            list.addView(row)
        }
        val hasOthers = others.isNotEmpty()
        list.visibility = if (hasOthers) View.VISIBLE else View.GONE
        findViewById<View>(R.id.previousLabel).visibility = if (hasOthers || active == null) View.VISIBLE else View.GONE
        findViewById<View>(R.id.emptyText).visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        findViewById<View>(R.id.hint).visibility = if (hasOthers) View.VISIBLE else View.GONE
    }

    private fun showNewSession() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_new_session, null)
        val school = view.findViewById<EditText>(R.id.school)
        val group = view.findViewById<EditText>(R.id.group)
        val prefix = view.findViewById<EditText>(R.id.prefix)
        val start = view.findViewById<EditText>(R.id.start)
        val preview = view.findViewById<TextView>(R.id.preview)

        fun updatePreview() {
            val p = Naming.cleanPrefix(prefix.text.toString())
            val n = start.text.toString().toIntOrNull() ?: 1
            preview.text = "First photo: ${Naming.fileName(p, n)}"
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = updatePreview()
        }
        prefix.addTextChangedListener(watcher)
        start.addTextChangedListener(watcher)

        // Check each field when the user leaves it; the error clears as soon as they type.
        school.setOnFocusChangeListener { _, has ->
            if (!has && school.text.isBlank()) school.error = "Enter the school name"
        }
        prefix.setOnFocusChangeListener { _, has ->
            if (!has && Naming.cleanPrefix(prefix.text.toString()).isEmpty()) prefix.error = "Enter a prefix, like P"
        }
        start.setOnFocusChangeListener { _, has ->
            if (!has && start.text.toString().toIntOrNull() == null) start.error = "Enter a number"
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("New session")
            .setView(view)
            .setPositiveButton("Create", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = school.text.toString().trim()
                val p = Naming.cleanPrefix(prefix.text.toString())
                val n = start.text.toString().toIntOrNull()
                when {
                    name.isEmpty() -> { school.error = "Enter the school name"; school.requestFocus() }
                    p.isEmpty() -> { prefix.error = "Enter a prefix, like P"; prefix.requestFocus() }
                    n == null -> { start.error = "Enter a number"; start.requestFocus() }
                    else -> {
                        lifecycleScope.launch {
                            val id = withContext(Dispatchers.IO) {
                                db.createSession(name, group.text.toString(), p, n)
                            }
                            prefs.activeSessionId = id
                            dialog.dismiss()
                            finish()
                        }
                    }
                }
            }
        }
        dialog.show()
    }
}
