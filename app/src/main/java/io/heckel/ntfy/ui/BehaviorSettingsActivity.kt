package io.heckel.ntfy.ui

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.msg.NotificationService
import io.heckel.ntfy.util.Log
import io.heckel.ntfy.util.PRIORITY_DEFAULT
import io.heckel.ntfy.util.PRIORITY_HIGH
import io.heckel.ntfy.util.PRIORITY_LOW
import io.heckel.ntfy.util.PRIORITY_MAX
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Alert behavior": Android permission health, global override switches, per-priority rules,
 * plus the existing inbox and card options. Every change is persisted immediately.
 */
class BehaviorSettingsActivity : AppCompatActivity() {
    private lateinit var repository: Repository
    private lateinit var notificationManager: NotificationManager
    private lateinit var powerManager: PowerManager
    private lateinit var content: LinearLayout
    private val inflater: LayoutInflater by lazy { LayoutInflater.from(this) }

    private var permissionCountView: TextView? = null
    private val permissionChips = mutableListOf<PermissionChip>()
    private val durationSubtitleUpdaters = mutableListOf<(Int) -> Unit>()
    private var selectedWakeDuration: Int = Repository.WAKE_DURATION_OPTIONS_SECONDS[1]

    private enum class Permission { OVERLAY, DND, BATTERY }

    private class PermissionChip(
        val permission: Permission,
        val view: View,
        val icon: ImageView,
        val label: TextView,
        val state: TextView
    )

    private class SwitchRow(val view: View, val title: TextView, val subtitle: TextView, val toggle: MaterialSwitch)

    private class PriorityHeader(
        val view: View,
        val badge: TextView,
        val title: TextView,
        val subtitle: TextView,
        val toggle: MaterialSwitch
    )

    private class Snapshot(
        val fullScreenP5: Boolean,
        val wakeP4: Boolean,
        val wakeP3: Boolean,
        val wakeP2: Boolean,
        val wakeDuration: Int,
        val dndOverride: Boolean,
        val insistent: Boolean,
        val autoClear: Boolean,
        val quickActions: Boolean,
        val cardDensity: Int,
        val timeFormat: Int
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_behavior_settings)
        applySystemBars()
        repository = Repository.getInstance(this)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        content = findViewById(R.id.settings_content)

        findViewById<View>(R.id.settings_test_button).setOnClickListener { startTestAlert() }
        findViewById<View>(R.id.settings_nav_inbox).setOnClickListener { finish() }
        findViewById<View>(R.id.settings_nav_urgent).setOnClickListener { finish() }
        applyBottomNavPadding()

        lifecycleScope.launch {
            val snapshot = withContext(Dispatchers.IO) { readSnapshot() }
            buildSections(snapshot)
        }
    }

    // The status bar is part of the surface, never an accent band (H5).
    private fun applySystemBars() {
        window.statusBarColor = Design.background(this)
        window.navigationBarColor = Design.background(this)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
    }

    // The scrolling content must clear the bottom navigation (M13).
    private fun applyBottomNavPadding() {
        val nav = findViewById<View>(R.id.settings_bottom_nav)
        nav.addOnLayoutChangeListener { view, _, top, _, bottom, _, _, _, _ ->
            val padding = (bottom - top) + dp(16)
            if (content.paddingBottom != padding) {
                content.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, padding)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (permissionChips.isNotEmpty()) {
            updatePermissionState()
        }
        lifecycleScope.launch(Dispatchers.IO) {
            if (repository.getDndOverrideEnabled()) {
                NotificationService(this@BehaviorSettingsActivity).applyDndOverride()
            }
        }
    }

    private fun readSnapshot(): Snapshot = Snapshot(
        fullScreenP5 = repository.getFullScreenAlert(PRIORITY_MAX),
        wakeP4 = repository.getWakeScreen(PRIORITY_HIGH),
        wakeP3 = repository.getWakeScreen(PRIORITY_DEFAULT),
        wakeP2 = repository.getWakeScreen(PRIORITY_LOW),
        wakeDuration = repository.getWakeDurationSeconds(PRIORITY_MAX),
        dndOverride = repository.getDndOverrideEnabled(),
        insistent = repository.getInsistentMaxPriorityEnabled(),
        autoClear = repository.getAutoClearOnOpen(),
        quickActions = repository.getCardQuickActions(),
        cardDensity = repository.getCardDensity(),
        timeFormat = repository.getTimeFormat()
    )

    private fun buildSections(snapshot: Snapshot) {
        content.removeAllViews()
        selectedWakeDuration = snapshot.wakeDuration
        buildPermissionsSection()

        addSectionHeader(R.string.settings_behavior_section_global)
        content.addView(buildGlobalOverrideCard(snapshot))

        addSectionHeader(R.string.settings_behavior_section_priority)
        content.addView(buildP5Card(snapshot))
        content.addView(buildP4Card(snapshot))
        content.addView(buildP3Card(snapshot))
        content.addView(buildP2Card(snapshot))

        addSectionHeader(R.string.settings_customization_section_inbox)
        content.addView(buildInboxCard(snapshot))

        addSectionHeader(R.string.settings_customization_section_cards)
        content.addView(buildCardsCard(snapshot))

        updatePermissionState()
    }

    // --- Android permissions ---

    private fun buildPermissionsSection() {
        val header = addSectionHeader(R.string.settings_behavior_section_permissions)
        permissionCountView = header.findViewById(R.id.settings_section_count)
        permissionCountView?.visibility = View.VISIBLE

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        content.addView(row)

        val chips = listOf(
            Triple(R.drawable.settings_ic_fullscreen, R.string.settings_behavior_chip_overlay, Permission.OVERLAY),
            Triple(R.drawable.settings_ic_do_not_disturb_off, R.string.settings_behavior_chip_dnd, Permission.DND),
            Triple(R.drawable.settings_ic_battery_full, R.string.settings_behavior_chip_unrestricted, Permission.BATTERY)
        )
        chips.forEachIndexed { index, (_, labelRes, permission) ->
            val chip = inflater.inflate(R.layout.settings_permission_chip, row, false)
            chip.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (index > 0) marginStart = dp(4)
            }
            chip.minimumHeight = dp(48)
            chip.findViewById<TextView>(R.id.settings_chip_label).setText(labelRes)
            chip.setOnClickListener { openPermissionSettings(permission) }
            row.addView(chip)
            permissionChips.add(
                PermissionChip(
                    permission,
                    chip,
                    chip.findViewById(R.id.settings_chip_icon),
                    chip.findViewById(R.id.settings_chip_label),
                    chip.findViewById(R.id.settings_chip_state)
                )
            )
        }
    }

    private fun updatePermissionState() {
        var ready = 0
        permissionChips.forEach { chip ->
            val isReady = when (chip.permission) {
                Permission.OVERLAY -> canUseFullScreenIntent()
                Permission.DND -> notificationManager.isNotificationPolicyAccessGranted()
                Permission.BATTERY -> powerManager.isIgnoringBatteryOptimizations(packageName)
            }
            if (isReady) ready++

            // Granted: accent check + accent border. Missing: warning icon + warning border + "Grant".
            val stateColor = if (isReady) Design.accent(this) else Design.warning(this)
            chip.icon.setImageResource(
                if (isReady) R.drawable.settings_ic_check else R.drawable.settings_ic_warning
            )
            chip.icon.setColorFilter(if (isReady) Design.accentBright(this) else stateColor)
            chip.label.setTextColor(
                if (isReady) Design.textPrimary(this) else Design.textSecondary(this)
            )
            chip.state.visibility = if (isReady) View.GONE else View.VISIBLE
            chip.state.setTextColor(stateColor)
            chip.view.background = chipBackground(isReady)
            chip.view.contentDescription = getString(
                R.string.settings_behavior_chip_description,
                chip.label.text,
                getString(
                    if (isReady) R.string.settings_behavior_chip_granted
                    else R.string.settings_behavior_chip_grant
                )
            )
        }
        permissionCountView?.text = getString(R.string.settings_behavior_permissions_ready, ready)
    }

    private fun chipBackground(granted: Boolean): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(8).toFloat()
        setColor(Design.surfaceLow(this@BehaviorSettingsActivity))
        setStroke(
            dp(1),
            if (granted) Design.accent(this@BehaviorSettingsActivity)
            else Design.warning(this@BehaviorSettingsActivity)
        )
    }

    private fun canUseFullScreenIntent(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            notificationManager.canUseFullScreenIntent()
        } else {
            true
        }
    }

    private fun openPermissionSettings(permission: Permission) {
        val intent = when (permission) {
            Permission.OVERLAY -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName"))
                } else {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
            }
            Permission.DND -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            Permission.BATTERY -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to open system settings: ${e.message}")
        }
    }

    // --- Global override ---

    private fun buildGlobalOverrideCard(snapshot: Snapshot): View {
        val card = inflateCard()

        val dndRow = inflateSwitchRow(
            parent = card,
            iconRes = R.drawable.settings_ic_do_not_disturb_off,
            titleRes = R.string.settings_behavior_dnd_title,
            subtitle = getString(R.string.settings_behavior_dnd_subtitle),
            checked = snapshot.dndOverride
        )
        bindToggle(dndRow) { checked -> onDndOverrideChanged(checked) }
        card.addView(dndRow.view)

        card.addView(divider())

        val sirenRow = inflateSwitchRow(
            parent = card,
            iconRes = R.drawable.settings_ic_graphic_eq,
            titleRes = R.string.settings_behavior_siren_title,
            subtitle = sirenSubtitle(snapshot.insistent),
            checked = snapshot.insistent
        )
        bindToggle(sirenRow) { checked ->
            sirenRow.subtitle.text = sirenSubtitle(checked)
            persist { repository.setInsistentMaxPriorityEnabled(checked) }
        }
        card.addView(sirenRow.view)

        return card
    }

    private fun sirenSubtitle(insistent: Boolean): String = getString(
        if (insistent) R.string.settings_behavior_siren_subtitle_on else R.string.settings_behavior_siren_subtitle_off
    )

    private fun onDndOverrideChanged(checked: Boolean) {
        val granted = notificationManager.isNotificationPolicyAccessGranted()
        lifecycleScope.launch(Dispatchers.IO) {
            repository.setDndOverrideEnabled(checked)
            NotificationService(this@BehaviorSettingsActivity).applyDndOverride()
        }
        if (checked && !granted) {
            openPermissionSettings(Permission.DND)
        }
    }

    // --- Priority rules ---

    private fun buildP5Card(snapshot: Snapshot): View {
        val card = inflateCard()
        val header = inflatePriorityHeader(
            parent = card,
            priority = PRIORITY_MAX,
            titleRes = R.string.settings_behavior_p5_title,
            subtitle = getString(R.string.settings_behavior_p5_subtitle),
            checked = snapshot.fullScreenP5
        )
        header.toggle.setOnCheckedChangeListener { _, isChecked ->
            persist { repository.setFullScreenAlert(PRIORITY_MAX, isChecked) }
        }
        header.view.setOnClickListener { header.toggle.toggle() }
        card.addView(header.view)

        val options = Repository.WAKE_DURATION_OPTIONS_SECONDS
        card.addView(inflateSegmentedRow(
            parent = card,
            labelRes = R.string.settings_behavior_wake_duration_label,
            options = options.map { getString(R.string.settings_customization_duration_seconds, it) },
            selectedIndex = BehaviorSettingsLogic.wakeDurationSegmentIndex(snapshot.wakeDuration, options),
            primaryLabel = false
        ) { index -> onWakeDurationSelected(options[index]) })

        return card
    }

    private fun buildP4Card(snapshot: Snapshot): View {
        val card = inflateCard()
        val header = inflatePriorityHeader(
            parent = card,
            priority = PRIORITY_HIGH,
            titleRes = R.string.settings_behavior_p4_title,
            subtitle = getString(R.string.settings_behavior_p4_subtitle, snapshot.wakeDuration),
            checked = snapshot.wakeP4
        )
        header.toggle.setOnCheckedChangeListener { _, isChecked ->
            persist { repository.setWakeScreen(PRIORITY_HIGH, isChecked) }
        }
        header.view.setOnClickListener { header.toggle.toggle() }
        card.addView(header.view)
        durationSubtitleUpdaters.add { seconds ->
            header.subtitle.text = getString(R.string.settings_behavior_p4_subtitle, seconds)
        }
        return card
    }

    private fun buildP3Card(snapshot: Snapshot): View {
        val card = inflateCard()
        val header = inflatePriorityHeader(
            parent = card,
            priority = PRIORITY_DEFAULT,
            titleRes = R.string.settings_behavior_p3_title,
            subtitle = p3Subtitle(snapshot.wakeP3, snapshot.wakeDuration),
            checked = snapshot.wakeP3
        )
        header.toggle.setOnCheckedChangeListener { _, isChecked ->
            header.subtitle.text = p3Subtitle(isChecked, currentWakeDuration())
            persist { repository.setWakeScreen(PRIORITY_DEFAULT, isChecked) }
        }
        header.view.setOnClickListener { header.toggle.toggle() }
        card.addView(header.view)
        durationSubtitleUpdaters.add { seconds ->
            header.subtitle.text = p3Subtitle(header.toggle.isChecked, seconds)
        }
        return card
    }

    private fun buildP2Card(snapshot: Snapshot): View {
        val card = inflateCard()
        val header = inflatePriorityHeader(
            parent = card,
            priority = PRIORITY_LOW,
            titleRes = R.string.settings_behavior_p2_title,
            subtitle = p2Subtitle(snapshot.wakeP2, snapshot.wakeDuration),
            checked = snapshot.wakeP2
        )
        header.toggle.setOnCheckedChangeListener { _, isChecked ->
            header.subtitle.text = p2Subtitle(isChecked, currentWakeDuration())
            persist { repository.setWakeScreen(PRIORITY_LOW, isChecked) }
        }
        header.view.setOnClickListener { header.toggle.toggle() }
        card.addView(header.view)
        durationSubtitleUpdaters.add { seconds ->
            header.subtitle.text = p2Subtitle(header.toggle.isChecked, seconds)
        }
        return card
    }

    private fun p3Subtitle(wake: Boolean, seconds: Int): String =
        if (wake) getString(R.string.settings_behavior_p3_subtitle_on, seconds)
        else getString(R.string.settings_behavior_p3_subtitle_off)

    private fun p2Subtitle(wake: Boolean, seconds: Int): String =
        if (wake) getString(R.string.settings_behavior_p3_subtitle_on, seconds)
        else getString(R.string.settings_behavior_p2_subtitle_off)

    private fun currentWakeDuration(): Int = selectedWakeDuration

    private fun onWakeDurationSelected(seconds: Int) {
        selectedWakeDuration = seconds
        durationSubtitleUpdaters.forEach { it(seconds) }
        persist {
            for (priority in 2..5) {
                repository.setWakeDurationSeconds(priority, seconds)
            }
        }
    }

    // --- Inbox ---

    private fun buildInboxCard(snapshot: Snapshot): View {
        val card = inflateCard()

        val autoClearRow = inflateSwitchRow(
            parent = card,
            iconRes = null,
            titleRes = R.string.settings_customization_auto_clear,
            subtitle = getString(R.string.settings_customization_auto_clear_description),
            checked = snapshot.autoClear
        )
        bindToggle(autoClearRow) { checked -> persist { repository.setAutoClearOnOpen(checked) } }
        card.addView(autoClearRow.view)

        card.addView(divider())

        val quickActionsRow = inflateSwitchRow(
            parent = card,
            iconRes = null,
            titleRes = R.string.settings_customization_quick_actions,
            subtitle = getString(R.string.settings_customization_quick_actions_description),
            checked = snapshot.quickActions
        )
        bindToggle(quickActionsRow) { checked -> persist { repository.setCardQuickActions(checked) } }
        card.addView(quickActionsRow.view)

        return card
    }

    // --- Cards ---

    private fun buildCardsCard(snapshot: Snapshot): View {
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
                snapshot.cardDensity,
                Repository.CARD_DENSITY_COMFORTABLE,
                Repository.CARD_DENSITY_COMPACT
            ),
            primaryLabel = true
        ) { index -> persist { repository.setCardDensity(densityValues[index]) } })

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
                snapshot.timeFormat,
                Repository.TIME_FORMAT_RELATIVE,
                Repository.TIME_FORMAT_EXACT_12H,
                Repository.TIME_FORMAT_EXACT_24H,
                Repository.TIME_FORMAT_EXACT_SYSTEM
            ),
            primaryLabel = true
        ) { index -> persist { repository.setTimeFormat(timeValues[index]) } })

        return card
    }

    // --- Building blocks ---

    private fun startTestAlert() {
        val intent = Intent(this, FullScreenAlertActivity::class.java)
            .putExtra(FullScreenAlertActivity.EXTRA_TEST, true)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to start the test alert: ${e.message}")
        }
    }

    private fun addSectionHeader(titleRes: Int): View {
        val header = inflater.inflate(R.layout.settings_section_header, content, false)
        header.findViewById<TextView>(R.id.settings_section_title).setText(titleRes)
        content.addView(header)
        return header
    }

    private fun inflateCard(): LinearLayout {
        val card = inflater.inflate(R.layout.settings_card, content, false) as LinearLayout
        card.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(Design.surfaceLow(this@BehaviorSettingsActivity))
            setStroke(dp(1), Design.border(this@BehaviorSettingsActivity))
        }
        return card
    }

    private fun inflateSwitchRow(
        parent: ViewGroup,
        iconRes: Int?,
        titleRes: Int,
        subtitle: String?,
        checked: Boolean
    ): SwitchRow {
        val view = inflater.inflate(R.layout.settings_switch_row, parent, false)
        val icon = view.findViewById<ImageView>(R.id.settings_row_icon)
        if (iconRes != null) {
            icon.setImageResource(iconRes)
            icon.setColorFilter(Design.textSecondary(this))
        } else {
            icon.visibility = View.GONE
        }
        val title = view.findViewById<TextView>(R.id.settings_row_title)
        title.setText(titleRes)
        val subtitleView = view.findViewById<TextView>(R.id.settings_row_subtitle)
        if (subtitle != null) {
            subtitleView.text = subtitle
            subtitleView.visibility = View.VISIBLE
        }
        val toggle = view.findViewById<MaterialSwitch>(R.id.settings_row_switch)
        toggle.isChecked = checked
        return SwitchRow(view, title, subtitleView, toggle)
    }

    private fun bindToggle(row: SwitchRow, onChange: (Boolean) -> Unit) {
        row.toggle.setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        row.view.setOnClickListener { row.toggle.toggle() }
    }

    private fun inflatePriorityHeader(
        parent: ViewGroup,
        priority: Int,
        titleRes: Int,
        subtitle: String,
        checked: Boolean
    ): PriorityHeader {
        val view = inflater.inflate(R.layout.settings_priority_header, parent, false)
        val badge = view.findViewById<TextView>(R.id.settings_priority_badge)
        badge.text = getString(R.string.settings_customization_priority_number, priority)
        badge.background = badgeBackground(priority)
        badge.setTextColor(badgeTextColor(priority))
        val title = view.findViewById<TextView>(R.id.settings_row_title)
        title.setText(titleRes)
        val subtitleView = view.findViewById<TextView>(R.id.settings_row_subtitle)
        subtitleView.text = subtitle
        val toggle = view.findViewById<MaterialSwitch>(R.id.settings_row_switch)
        toggle.isChecked = checked
        return PriorityHeader(view, badge, title, subtitleView, toggle)
    }

    /**
     * P5 and P4 are filled semantic badges. P3 (default) is a neutral outline chip: emerald is
     * reserved for selected/interactive states, never for a priority level (H12).
     */
    private fun badgeBackground(priority: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(8).toFloat()
        when (priority) {
            PRIORITY_MAX -> setColor(Design.priorityUrgentContainer(this@BehaviorSettingsActivity))
            PRIORITY_HIGH -> setColor(Design.priorityHighContainer(this@BehaviorSettingsActivity))
            PRIORITY_DEFAULT -> {
                setColor(android.graphics.Color.TRANSPARENT)
                setStroke(dp(1), Design.border(this@BehaviorSettingsActivity))
            }
            else -> setColor(Design.surfaceHigh(this@BehaviorSettingsActivity))
        }
    }

    private fun badgeTextColor(priority: Int): Int = when (priority) {
        PRIORITY_MAX -> Design.priorityUrgentOn(this)
        PRIORITY_HIGH -> ContextCompat.getColor(this, R.color.exec_priority_high)
        else -> Design.textSecondary(this)
    }

    private fun inflateSegmentedRow(
        parent: ViewGroup,
        labelRes: Int,
        options: List<String>,
        selectedIndex: Int,
        primaryLabel: Boolean,
        onSelect: (Int) -> Unit
    ): View {
        val row = inflater.inflate(R.layout.settings_segmented_row, parent, false)
        val label = row.findViewById<TextView>(R.id.settings_row_label)
        label.setText(labelRes)
        if (primaryLabel) {
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            label.typeface = ResourcesCompat.getFont(this, R.font.inter_semibold)
            label.setTextColor(Design.textPrimary(this))
        }

        val segments = row.findViewById<LinearLayout>(R.id.settings_row_segments)
        segments.background = roundedDrawable(Design.surfaceHigh(this), 12)
        val font = ResourcesCompat.getFont(this, R.font.inter_semibold)
        options.forEachIndexed { index, text ->
            // 48dp tappable cell holding the 40dp visual segment (C3).
            val cell = FrameLayout(this)
            cell.layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            cell.isClickable = true
            cell.isFocusable = true

            val segment = TextView(this)
            segment.text = text
            segment.gravity = Gravity.CENTER
            segment.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            segment.typeface = font
            segment.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dp(40),
                Gravity.CENTER_VERTICAL
            ).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            }
            cell.addView(segment)

            cell.setOnClickListener {
                applySelection(segments, index)
                onSelect(index)
            }
            segments.addView(cell)
        }
        applySelection(segments, selectedIndex)
        return row
    }

    private fun applySelection(segments: LinearLayout, selectedIndex: Int) {
        for (i in 0 until segments.childCount) {
            val segment = (segments.getChildAt(i) as ViewGroup).getChildAt(0) as TextView
            if (i == selectedIndex) {
                segment.setTextColor(ContextCompat.getColor(this, R.color.exec_on_accent_strong))
                segment.background = roundedDrawable(Design.accent(this), 8)
            } else {
                segment.setTextColor(Design.textSecondary(this))
                segment.background = null
            }
        }
    }

    private fun divider(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1)
        ).apply {
            topMargin = dp(8)
            bottomMargin = dp(8)
        }
        setBackgroundColor(Design.divider(this@BehaviorSettingsActivity))
    }

    private fun roundedDrawable(color: Int, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
        setColor(color)
    }

    private fun persist(block: () -> Unit) {
        lifecycleScope.launch(Dispatchers.IO) { block() }
    }

    private fun dp(value: Int): Int = Design.dp(this, value)

    companion object {
        private const val TAG = "NtfyBehaviorSettings"
    }
}
