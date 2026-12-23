package com.focuslockapp.myapplication

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.slider.Slider
import com.google.firebase.analytics.FirebaseAnalytics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Create or edit one daily limit: name, minutes a day, apps. */
class LimitEditActivity : AppCompatActivity() {

    private var limitId: String? = null
    /** The limit as it applies today (null when creating). */
    private var current: AppLimits.Limit? = null

    private lateinit var etName: EditText
    private lateinit var slider: Slider
    private lateinit var tvMinutes: TextView
    private lateinit var tvRules: TextView

    private var apps: List<AppCatalog.App> = emptyList()
    private val selected = LinkedHashSet<String>()
    private var query = ""
    private val adapter = AppAdapter { app -> toggle(app) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_limit_edit)
        limitId = intent.getStringExtra(EXTRA_LIMIT_ID)
        current = limitId?.let { LimitStore.limit(this, it) }
        if (limitId != null && current == null) {
            finish() // deleted meanwhile
            return
        }

        etName = findViewById(R.id.etLimitName)
        slider = findViewById(R.id.sliderMinutes)
        tvMinutes = findViewById(R.id.tvLimitMinutes)
        tvRules = findViewById(R.id.tvEditRules)
        findViewById<View>(R.id.btnEditBack).setOnClickListener { finish() }

        // Editing starts from what the user last asked for (a raise waiting for tomorrow included).
        val saved = limitId?.let { LimitStore.savedLimit(this, it) }
        val target = saved?.pending
        val startMinutes = target?.minutes ?: current?.minutes ?: DEFAULT_MINUTES
        if (saved != null) {
            findViewById<TextView>(R.id.tvEditTitle).text = getString(R.string.limits_edit)
            etName.setText(saved.name)
            selected += target?.packages ?: current!!.packages
            findViewById<View>(R.id.btnDeleteLimit).apply {
                visibility = View.VISIBLE
                setOnClickListener { confirmDelete() }
            }
            findViewById<View>(R.id.chipPresets).visibility = View.GONE
        } else {
            setUpPresets()
        }

        slider.valueTo = maxOf(240f, startMinutes.toFloat())
        slider.value = startMinutes.toFloat().coerceIn(slider.valueFrom, slider.valueTo)
        slider.addOnChangeListener { _, _, _ -> updateMinutesLabel() }
        updateMinutesLabel()

        findViewById<EditText>(R.id.etEditSearch).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                submit()
            }
        })

        val list = findViewById<RecyclerView>(R.id.editAppList)
        list.layoutManager = LinearLayoutManager(this)
        list.addItemDecoration(androidx.recyclerview.widget.DividerItemDecoration(this, LinearLayoutManager.VERTICAL))
        list.adapter = adapter

        findViewById<View>(R.id.btnSaveLimit).setOnClickListener { save() }

        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { AppCatalog.load(this@LimitEditActivity) }
            // Apps already in the limit first, then socials, games, A–Z.
            apps = loaded.sortedByDescending { it.packageName in selected }
            pendingPreset?.let { applyPreset(it) }
            submit()
        }
    }

    // ------------------------------------------------------------------ presets (new limits)

    private enum class Preset(val label: String) { SOCIALS("Socials"), GAMES("Games"), CUSTOM("Custom") }

    private var pendingPreset: Preset? = null

    private fun setUpPresets() {
        val group = findViewById<ChipGroup>(R.id.chipPresets)
        for (preset in Preset.values()) {
            group.addView(Chip(this).apply {
                text = preset.label
                isCheckable = true
                setOnClickListener { applyPreset(preset) }
            })
        }
        // Most people come here for their socials.
        (group.getChildAt(0) as Chip).isChecked = true
        etName.setText(Preset.SOCIALS.label)
        pendingPreset = Preset.SOCIALS
    }

    private fun applyPreset(preset: Preset) {
        if (apps.isEmpty()) {
            pendingPreset = preset // apps still loading
            return
        }
        pendingPreset = null
        val name = etName.text.toString().trim()
        if (name.isEmpty() || Preset.values().any { it.label == name }) {
            etName.setText(if (preset == Preset.CUSTOM) "" else preset.label)
        }
        selected.clear()
        when (preset) {
            Preset.SOCIALS -> selected += apps.filter { AppCatalog.isSocialPreset(it) }.map { it.packageName }
            Preset.GAMES -> {
                selected += apps.filter { it.isGame }.map { it.packageName }
                if (selected.isEmpty()) Toast.makeText(this, "No games found. Pick apps below.", Toast.LENGTH_SHORT).show()
            }
            Preset.CUSTOM -> Unit
        }
        submit()
    }

    // ------------------------------------------------------------------ minutes + apps

    private fun minutes() = slider.value.toInt()

    private fun updateMinutesLabel() {
        tvMinutes.text = "Daily limit: ${LimitStore.formatMinutes(minutes())}"
        updateRulesHint()
    }

    private fun updateRulesHint() {
        val cur = current
        tvRules.text = when {
            cur == null -> "Today it counts from now; from tomorrow the whole day counts. Raising it later only takes effect the next day."
            minutes() > cur.minutes || !selected.containsAll(cur.packages) ->
                "More time or fewer apps starts tomorrow. Today stays at ${LimitStore.formatMinutes(cur.minutes)}" +
                    (if (!selected.containsAll(cur.packages)) " with the same apps." else ".")
            else -> "Lowering a limit or adding apps works right away."
        }
    }

    private fun toggle(app: AppCatalog.App) {
        if (!selected.remove(app.packageName)) selected += app.packageName
        submit()
    }

    private fun submit() {
        val visible = if (query.isBlank()) apps else apps.filter { it.name.contains(query, ignoreCase = true) }
        adapter.submitList(visible.map { Row(it, it.packageName in selected) })
        findViewById<TextView>(R.id.tvEditAppsCount).text = when (selected.size) {
            0 -> "Apps: none selected"
            1 -> "Apps: 1 selected"
            else -> "Apps: ${selected.size} selected"
        }
        updateRulesHint()
    }

    // ------------------------------------------------------------------ save / delete

    private fun save() {
        if (selected.isEmpty()) {
            Toast.makeText(this, "Pick at least one app.", Toast.LENGTH_SHORT).show()
            return
        }
        val name = etName.text.toString().trim().ifEmpty { "My limit" }
        val id = limitId
        if (id == null) {
            LimitStore.create(this, name, selected.toSet(), minutes())
            // No app or group names in analytics (privacy policy).
            FirebaseAnalytics.getInstance(this).logEvent("limit_created", null)
            Toast.makeText(this, "$name: ${LimitStore.formatMinutes(minutes())} a day ✅", Toast.LENGTH_SHORT).show()
        } else {
            val result = LimitStore.update(this, id, name, selected.toSet(), minutes())
            val msg = if (result?.pending != null) "Saved. The looser part starts tomorrow." else "Saved ✅"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
        // Limits can't count or block without the 2 setup permissions.
        if (!SetupPermissions.isReady(this)) {
            startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_BUTTON_TEXT, "Done"))
        }
        finish()
    }

    private fun confirmDelete() {
        val id = limitId ?: return
        AlertDialog.Builder(this)
            .setTitle("Delete this limit?")
            .setMessage("${etName.text.toString().trim()} will have no daily limit.")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    val deleted = withContext(Dispatchers.IO) { LimitStore.delete(this@LimitEditActivity, id) }
                    if (deleted) {
                        finish()
                    } else {
                        AlertDialog.Builder(this@LimitEditActivity)
                            .setTitle("Used up for today")
                            .setMessage("This limit has run out, so it can't be deleted until midnight. That's the point. 💪")
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------------ list

    private data class Row(val app: AppCatalog.App, val selected: Boolean)

    private class AppAdapter(private val onClick: (AppCatalog.App) -> Unit) : ListAdapter<Row, AppAdapter.Holder>(DIFF) {

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val icon: ImageView = view.findViewById(R.id.ivAppIcon)
            val name: TextView = view.findViewById(R.id.tvAppName)
            val selected: CheckBox = view.findViewById(R.id.cbAppSelected)
            val tag: TextView = view.findViewById(R.id.tvSocialTag)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = getItem(position)
            holder.icon.setImageDrawable(row.app.icon)
            holder.name.text = row.app.name
            holder.tag.visibility = if (row.app.isSocial || row.app.isGame) View.VISIBLE else View.GONE
            holder.tag.text = if (row.app.isSocial) "Social" else "Game"
            holder.selected.isChecked = row.selected
            holder.itemView.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onClick(getItem(pos).app)
            }
        }

        private companion object {
            val DIFF = object : DiffUtil.ItemCallback<Row>() {
                override fun areItemsTheSame(old: Row, new: Row) = old.app.packageName == new.app.packageName
                override fun areContentsTheSame(old: Row, new: Row) = old.selected == new.selected && old.app.name == new.app.name
            }
        }
    }

    companion object {
        const val EXTRA_LIMIT_ID = "limit_id"
        private const val DEFAULT_MINUTES = 30
    }
}
