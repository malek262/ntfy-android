package io.heckel.ntfy.ui

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.materialswitch.MaterialSwitch
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Repository

/**
 * "Customization & behavior": screen wake and full-screen alerts per priority level, inbox
 * behaviour and card appearance. Fully custom screen, every change is persisted immediately.
 */
class BehaviorSettingsActivity : AppCompatActivity() {
    private lateinit var repository: Repository
    private lateinit var content: LinearLayout
    private val inflater: LayoutInflater by lazy { LayoutInflater.from(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_behavior_settings)
        repository = Repository.getInstance(this)

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setTitle(R.string.settings_customization_title)
        toolbar.setBackgroundColor(Design.background(this))
        toolbar.setTitleTextColor(Design.textPrimary(this))
        toolbar.setNavigationIconTint(Design.textSecondary(this))

        content = findViewById(R.id.settings_content)
        buildSections()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun buildSections() {
        addSectionHeader(R.string.settings_customization_section_alerts)
        BehaviorSettingsLogic.priorityOrder().forEach { content.addView(buildPriorityCard(it)) }

        addSectionHeader(R.string.settings_customization_section_inbox)
        content.addView(buildInboxCard())

        addSectionHeader(R.string.settings_customization_section_cards)
        content.addView(buildCardsCard())
    }

    // --- Section 1: screen wake & alerts, one card per priority level ---

    private fun buildPriorityCard(priority: Int): View {
        val card = inflateCard()

        val header = inflater.inflate(R.layout.settings_priority_header, card, false)
        header.findViewById<View>(R.id.settings_priority_dot).background =
            circleDrawable(Design.priorityColor(this, priority))
        header.findViewById<TextView>(R.id.settings_priority_label).text =
            Design.priorityLabel(this, priority)
        header.findViewById<TextView>(R.id.settings_priority_number).text =
            getString(R.string.settings_customization_priority_number, priority)
        card.addView(header)

        var durationRow: View? = null
        val wakeRow = inflateSwitchRow(
            parent = card,
            labelRes = R.string.settings_customization_wake_screen,
            checked = repository.getWakeScreen(priority)
        ) { checked ->
            repository.setWakeScreen(priority, checked)
            durationRow?.let { setRowEnabled(it, BehaviorSettingsLogic.isWakeDurationRowEnabled(checked)) }
        }
        card.addView(wakeRow)

        // The duration belongs to "Wake screen on arrival", so it sits directly under that switch
        val options = Repository.WAKE_DURATION_OPTIONS_SECONDS
        val selected = options.indexOf(
            BehaviorSettingsLogic.normalizeWakeDuration(repository.getWakeDurationSeconds(priority), options)
        )
        val row = inflateSegmentedRow(
            parent = card,
            labelRes = R.string.settings_customization_wake_duration,
            options = options.map { getString(R.string.settings_customization_duration_seconds, it) },
            selectedIndex = selected
        ) { index -> repository.setWakeDurationSeconds(priority, options[index]) }
        durationRow = row
        card.addView(row)
        setRowEnabled(row, BehaviorSettingsLogic.isWakeDurationRowEnabled(repository.getWakeScreen(priority)))

        val fullScreenRow = inflateSwitchRow(
            parent = card,
            labelRes = R.string.settings_customization_full_screen,
            checked = repository.getFullScreenAlert(priority)
        ) { checked -> repository.setFullScreenAlert(priority, checked) }
        card.addView(fullScreenRow)

        return card
    }

    // --- Section 2: inbox ---

    private fun buildInboxCard(): View {
        val card = inflateCard()
        card.addView(inflateSwitchRow(
            parent = card,
            labelRes = R.string.settings_customization_auto_clear,
            checked = repository.getAutoClearOnOpen(),
            primaryLabel = true
        ) { checked -> repository.setAutoClearOnOpen(checked) })
        card.addView(inflateDescription(card, R.string.settings_customization_auto_clear_description))

        card.addView(inflateSwitchRow(
            parent = card,
            labelRes = R.string.settings_customization_quick_actions,
            checked = repository.getCardQuickActions(),
            primaryLabel = true
        ) { checked -> repository.setCardQuickActions(checked) })
        card.addView(inflateDescription(card, R.string.settings_customization_quick_actions_description))
        return card
    }

    // --- Section 3: cards ---

    private fun buildCardsCard(): View {
        val card = inflateCard()

        val densityValues = listOf(Repository.CARD_DENSITY_COMFORTABLE, Repository.CARD_DENSITY_COMPACT)
        card.addView(inflateSegmentedRow(
            parent = card,
            labelRes = R.string.settings_customization_card_density,
            options = listOf(
                getString(R.string.settings_customization_density_comfortable),
                getString(R.string.settings_customization_density_compact)
            ),
            selectedIndex = BehaviorSettingsLogic.cardDensitySegmentIndex(
                repository.getCardDensity(),
                Repository.CARD_DENSITY_COMFORTABLE,
                Repository.CARD_DENSITY_COMPACT
            ),
            primaryLabel = true
        ) { index -> repository.setCardDensity(densityValues[index]) })

        val timeValues = listOf(
            Repository.TIME_FORMAT_RELATIVE,
            Repository.TIME_FORMAT_EXACT_12H,
            Repository.TIME_FORMAT_EXACT_24H,
            Repository.TIME_FORMAT_EXACT_SYSTEM
        )
        card.addView(inflateSegmentedRow(
            parent = card,
            labelRes = R.string.settings_customization_date_time,
            options = listOf(
                getString(R.string.settings_customization_time_relative),
                getString(R.string.settings_customization_time_exact_12h),
                getString(R.string.settings_customization_time_exact_24h),
                getString(R.string.settings_customization_time_system)
            ),
            selectedIndex = BehaviorSettingsLogic.timeFormatSegmentIndex(
                repository.getTimeFormat(),
                Repository.TIME_FORMAT_RELATIVE,
                Repository.TIME_FORMAT_EXACT_12H,
                Repository.TIME_FORMAT_EXACT_24H,
                Repository.TIME_FORMAT_EXACT_SYSTEM
            ),
            primaryLabel = true
        ) { index -> repository.setTimeFormat(timeValues[index]) })

        return card
    }

    // --- Building blocks ---

    private fun addSectionHeader(titleRes: Int) {
        val header = inflater.inflate(R.layout.settings_section_header, content, false) as TextView
        header.setText(titleRes)
        content.addView(header)
    }

    private fun inflateCard(): LinearLayout {
        val card = inflater.inflate(R.layout.settings_card, content, false) as LinearLayout
        card.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(Design.surface(this@BehaviorSettingsActivity))
            setStroke(dp(1), Design.border(this@BehaviorSettingsActivity))
        }
        return card
    }

    private fun inflateSwitchRow(
        parent: ViewGroup,
        labelRes: Int,
        checked: Boolean,
        primaryLabel: Boolean = false,
        onChange: (Boolean) -> Unit
    ): View {
        val row = inflater.inflate(R.layout.settings_switch_row, parent, false)
        val label = row.findViewById<TextView>(R.id.settings_row_label)
        label.setText(labelRes)
        styleRowLabel(label, primaryLabel)

        val toggle = row.findViewById<MaterialSwitch>(R.id.settings_row_switch)
        toggle.isChecked = checked
        toggle.setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        row.setOnClickListener { toggle.toggle() }
        return row
    }

    private fun inflateSegmentedRow(
        parent: ViewGroup,
        labelRes: Int,
        options: List<String>,
        selectedIndex: Int,
        primaryLabel: Boolean = false,
        onSelect: (Int) -> Unit
    ): View {
        val row = inflater.inflate(R.layout.settings_segmented_row, parent, false)
        val label = row.findViewById<TextView>(R.id.settings_row_label)
        label.setText(labelRes)
        styleRowLabel(label, primaryLabel)

        val segments = row.findViewById<LinearLayout>(R.id.settings_row_segments)
        options.forEachIndexed { index, text ->
            val segment = TextView(this)
            segment.text = text
            segment.gravity = Gravity.CENTER
            segment.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            segment.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            segment.layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                if (index > 0) marginStart = dp(6)
            }
            segment.setOnClickListener {
                if (!row.isEnabled) return@setOnClickListener
                applySelection(segments, index)
                onSelect(index)
            }
            segments.addView(segment)
        }
        applySelection(segments, selectedIndex)
        return row
    }

    private fun inflateDescription(parent: ViewGroup, textRes: Int): View {
        val description = inflater.inflate(R.layout.settings_description, parent, false) as TextView
        description.setText(textRes)
        return description
    }

    private fun applySelection(segments: LinearLayout, selectedIndex: Int) {
        for (i in 0 until segments.childCount) {
            val segment = segments.getChildAt(i) as TextView
            if (i == selectedIndex) {
                segment.setTextColor(Design.textOnAccent(this))
                segment.background = pillDrawable(Design.textPrimary(this))
            } else {
                segment.setTextColor(Design.textSecondary(this))
                segment.background = pillDrawable(Design.surfaceNested(this))
            }
        }
    }

    private fun setRowEnabled(row: View, enabled: Boolean) {
        row.isEnabled = enabled
        row.alpha = if (enabled) 1f else 0.4f
    }

    private fun styleRowLabel(label: TextView, primary: Boolean) {
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (primary) 14f else 13f)
        label.setTextColor(if (primary) Design.textPrimary(this) else Design.textSecondary(this))
        if (primary) {
            label.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    }

    private fun pillDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(10).toFloat()
        setColor(color)
    }

    private fun circleDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun dp(value: Int): Int = Design.dp(this, value)
}
