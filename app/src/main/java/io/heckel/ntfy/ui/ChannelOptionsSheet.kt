package io.heckel.ntfy.ui

import android.app.Dialog
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatRadioButton
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import io.heckel.ntfy.util.displayName
import io.heckel.ntfy.util.localDisplayName
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.heckel.ntfy.R
import io.heckel.ntfy.db.ALERT_MODE_ALWAYS_WAKE
import io.heckel.ntfy.db.ALERT_MODE_FULL_SCREEN_ONLY
import io.heckel.ntfy.db.ALERT_MODE_SILENT
import io.heckel.ntfy.db.ALERT_MODE_USE_GLOBAL
import io.heckel.ntfy.db.AUTO_CLEAR_MANUAL
import io.heckel.ntfy.db.AUTO_CLEAR_ON_OPEN
import io.heckel.ntfy.db.AUTO_CLEAR_USE_GLOBAL
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.db.Subscription
import io.heckel.ntfy.msg.AlertMode
import io.heckel.ntfy.util.copyToClipboard
import io.heckel.ntfy.util.topicUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Per-channel customization bottom sheet, used as a form: edits are kept in a local draft and
 * written to the database when the user taps "Save". "Cancel" (and any other dismissal) discards
 * the draft. The persisted fields are unchanged: display name, accent color, auto-clear override
 * and alert-mode override.
 */
class ChannelOptionsSheet : BottomSheetDialogFragment() {
    private val repository by lazy { Repository.getInstance(requireContext()) }
    private var subscriptionId: Long = 0L
    private var draft: Subscription? = null

    // Resolved app defaults, so "Use app default" never asks the user to choose blind (M15).
    private var globalAutoClearOnOpen: Boolean = false

    private lateinit var displayNameField: EditText
    private lateinit var swatches: LinearLayout
    private lateinit var autoClearOptions: LinearLayout
    private lateinit var alertModeOptions: LinearLayout
    private lateinit var topicView: TextView

    /**
     * Optional host callback. The channel screen owns the unsubscribe side effects (stopping the
     * messenger subscription and finishing itself), so it can take over when it implements this.
     */
    interface UnsubscribeHost {
        fun onChannelOptionsUnsubscribe(subscription: Subscription)
        fun onChannelOptionsSaved(subscription: Subscription)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NORMAL, R.style.ExecBottomSheetTheme)
        subscriptionId = arguments?.getLong(ARG_SUBSCRIPTION_ID) ?: 0L
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = super.onCreateDialog(savedInstanceState)
        // 60% black scrim (exec_scrim_sheet) so the content behind the sheet is not readable
        val dim = Color.alpha(ContextCompat.getColor(requireContext(), R.color.exec_scrim_sheet)) / 255f
        dialog.window?.let { window ->
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(dim)
            window.attributes = window.attributes?.apply { dimAmount = dim }
        }
        return dialog
    }

    override fun onStart() {
        super.onStart()
        // The sheet body scrolls; the action bar stays pinned. Cap the sheet at 90% of the screen
        // so a long option list can never push Cancel/Save off the bottom edge.
        val dialog = dialog as? BottomSheetDialog ?: return
        val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) ?: return
        BottomSheetBehavior.from(sheet).apply {
            maxHeight = (resources.displayMetrics.heightPixels * 0.9).toInt()
            state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val view = inflater.inflate(R.layout.sheet_channel_options, container, false)
        displayNameField = view.findViewById(R.id.channel_options_display_name)
        swatches = view.findViewById(R.id.channel_options_swatches)
        autoClearOptions = view.findViewById(R.id.channel_options_auto_clear)
        alertModeOptions = view.findViewById(R.id.channel_options_alert_mode)
        topicView = view.findViewById(R.id.channel_options_topic)
        listOf(R.id.channel_identity_heading, R.id.channel_behavior_heading, R.id.channel_subscription_heading).forEach {
            ViewCompat.setAccessibilityHeading(view.findViewById(it), true)
        }

        displayNameField.background = inputBackground(requireContext())
        displayNameField.isEnabled = false
        view.findViewById<View>(R.id.channel_options_cancel).setOnClickListener { dismissAllowingStateLoss() }
        view.findViewById<View>(R.id.channel_options_save).apply {
            isEnabled = false
            setOnClickListener { save() }
        }
        view.findViewById<View>(R.id.channel_options_reset).setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.channel_options_reset_title)
                .setMessage(R.string.channel_options_reset_description)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.channel_options_reset) { _, _ -> resetToDefaults() }.show()
        }
        view.findViewById<View>(R.id.channel_options_unsubscribe).setOnClickListener { confirmUnsubscribe() }
        applyNavigationBarPadding(view)
        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val topicCopy: TextView = view.findViewById(R.id.channel_options_topic_copy)
        topicCopy.setOnClickListener {
            val current = draft ?: return@setOnClickListener
            val url = topicUrl(current.baseUrl, current.topic)
            copyToClipboard(requireContext(), getString(R.string.channel_options_topic_copy_label), url)
        }

        displayNameField.doAfterTextChanged { renderPreview() }
        displayNameField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                ViewCompat.getWindowInsetsController(displayNameField)?.hide(WindowInsetsCompat.Type.ime())
                displayNameField.clearFocus()
                true
            } else {
                false
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val subscription = repository.getSubscription(subscriptionId)
                val autoClear = repository.getAutoClearOnOpen()
                subscription to autoClear
            }
            val subscription = loaded.first
            if (subscription == null) {
                dismissAllowingStateLoss()
                return@launch
            }
            globalAutoClearOnOpen = loaded.second
            view.findViewById<TextView>(R.id.channel_options_source).text = io.heckel.ntfy.util.subscriptionTopicShortUrl(subscription)
            draft = subscription
            render(subscription)
            displayNameField.isEnabled = true
            view.findViewById<View>(R.id.channel_options_save).isEnabled = true
            if (arguments?.getBoolean(ARG_EDIT_NAME) == true && savedInstanceState == null) {
                displayNameField.doOnLayout { field ->
                    field.requestFocus()
                    displayNameField.selectAll()
                    ViewCompat.getWindowInsetsController(field)?.show(WindowInsetsCompat.Type.ime())
                }
            }
        }
    }

    private fun applyNavigationBarPadding(root: View) {
        val actions = root.findViewById<View>(R.id.channel_options_actions)
        val baseBottom = actions.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            actions.setPadding(actions.paddingLeft, actions.paddingTop, actions.paddingRight, baseBottom + bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun render(subscription: Subscription) {
        displayNameField.setText(subscription.displayName ?: "")
        topicView.text = topicUrl(subscription.baseUrl, subscription.topic)

        renderSwatches(subscription)
        renderAutoClearOptions(subscription.autoClearOverride)
        renderAlertModeOptions(subscription.alertModeOverride)
    }

    private fun renderAutoClearOptions(selected: Int) {
        val globalLabel = getString(
            R.string.channel_options_auto_clear_global,
            getString(
                if (globalAutoClearOnOpen) R.string.channel_options_auto_clear_on_open
                else R.string.channel_options_auto_clear_manual
            )
        )
        renderOptionGroup(
            container = autoClearOptions,
            options = listOf(
                AUTO_CLEAR_USE_GLOBAL to globalLabel,
                AUTO_CLEAR_ON_OPEN to getString(R.string.channel_options_auto_clear_on_open),
                AUTO_CLEAR_MANUAL to getString(R.string.channel_options_auto_clear_manual)
            ),
            selected = selected
        ) { value ->
            update { it.copy(autoClearOverride = value) }
            renderAutoClearOptions(value)
        }
    }

    private fun renderAlertModeOptions(selected: Int) {
        renderScreenSummary(selected)
        val globalLabel = getString(R.string.channel_options_alert_mode_global)
        renderOptionGroup(
            container = alertModeOptions,
            options = listOf(
                ALERT_MODE_USE_GLOBAL to globalLabel,
                ALERT_MODE_ALWAYS_WAKE to getString(R.string.channel_options_alert_mode_always_wake),
                ALERT_MODE_FULL_SCREEN_ONLY to getString(R.string.channel_options_alert_mode_full_screen),
                ALERT_MODE_SILENT to getString(R.string.channel_options_alert_mode_silent)
            ),
            selected = selected
        ) { value ->
            update { it.copy(alertModeOverride = value) }
            renderAlertModeOptions(value)
        }
    }

    override fun onResume() {
        super.onResume()
        draft?.let { renderScreenSummary(it.alertModeOverride) }
    }

    private fun renderScreenSummary(selected: Int) {
        val root = view ?: return
        val manager = requireContext().getSystemService(NotificationManager::class.java)
        val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || manager.canUseFullScreenIntent()
        val rules = channelRules(selected, allowed, repository::getWakeScreen,
            repository::getFullScreenAlert, repository::getWakeDurationSeconds)
        val lines = mutableListOf(getString(if (selected == ALERT_MODE_USE_GLOBAL)
            R.string.channel_options_rules_follow else R.string.channel_options_rules_fixed))
        fun addRule(priorities: List<Int>, behavior: String) {
            val levels = priorities.joinToString(", ") { getString(R.string.settings_customization_priority_number, it) }
            lines += getString(R.string.channel_options_effective_rule, levels, behavior)
        }
        rules.groups.forEach { (mode, priorities) ->
            when (mode) {
                AlertMode.FULL_SCREEN -> addRule(priorities, getString(R.string.channel_options_rules_screen))
                AlertMode.SILENT -> addRule(priorities, getString(R.string.channel_options_rules_none))
                AlertMode.WAKE -> rules.wakeDurations.forEach { (seconds, levels) ->
                    addRule(levels, getString(R.string.channel_options_rules_wake, seconds))
                }
            }
        }
        root.findViewById<TextView>(R.id.channel_options_summary).apply {
            background = HomeShapes.rounded(context, 12, Design.surfaceNested(context))
            text = lines.joinToString("\n")
        }
        root.findViewById<View>(R.id.channel_options_access).apply {
            isVisible = rules.needsPermission
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val settings = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}"))
                    try {
                        startActivity(settings)
                    } catch (_: android.content.ActivityNotFoundException) {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, settings.data))
                    }
                }
            }
        }
    }

    private fun renderPreview() {
        val root = view ?: return
        val sub = draft ?: return
        val name = displayNameField.text.toString().trim().ifBlank {
            displayName(getString(R.string.app_base_url), sub.copy(displayName = null))
        }
        root.findViewById<TextView>(R.id.channel_options_preview).text = name
        bindChannelMark(root.findViewById(R.id.channel_options_mark), name, sub.accentColor)
    }

    private fun renderSwatches(subscription: Subscription) {
        swatches.removeAllViews()
        val context = requireContext()
        val white = ContextCompat.getColor(context, R.color.exec_white)

        // "Default" (null) plus the eight curated accents
        val entries = mutableListOf<Triple<String?, String, Int>>()
        entries.add(Triple(null, getString(R.string.channel_options_accent_default), Color.TRANSPARENT))
        Design.channelAccents(context).forEach { accent ->
            entries.add(Triple(accent.key, accent.label, accent.color))
        }

        renderPreview()
        val columns = if (resources.configuration.screenWidthDp < 300) 3 else 5
        entries.forEachIndexed { index, (key, label, color) ->
            if (index % columns == 0) {
                swatches.addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    weightSum = columns.toFloat()
                }, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val isSelected = if (key == null) {
                subscription.accentColor.isNullOrBlank()
            } else {
                subscription.accentColor?.equals(hexOf(color), ignoreCase = true) == true
            }

            val cell = FrameLayout(context)
            cell.layoutParams = LinearLayout.LayoutParams(0, Design.dp(context, 48), 1f)
            cell.isSelected = isSelected
            cell.isClickable = true
            cell.isFocusable = true
            cell.background = selectableItemBackground(context)
            cell.contentDescription = label

            val dot = View(context)
            dot.layoutParams = FrameLayout.LayoutParams(
                Design.dp(context, 28),
                Design.dp(context, 28),
                Gravity.CENTER
            )
            dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (key == null) {
                    // "Default" reads as "no accent": an empty ring, not a grey color
                    setColor(Color.TRANSPARENT)
                    setStroke(Design.dp(context, 1), Design.borderStrong(context))
                } else {
                    setColor(color)
                }
            }
            cell.addView(dot)

            if (isSelected) {
                // Selection is never a same-hue check on a same-hue fill: a 2dp white ring at a 2dp
                // offset plus a white check (H6).
                val ring = View(context)
                ring.layoutParams = FrameLayout.LayoutParams(
                    Design.dp(context, 32),
                    Design.dp(context, 32),
                    Gravity.CENTER
                )
                ring.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(Design.dp(context, 2), white)
                }
                cell.addView(ring)

                val check = ImageView(context)
                check.setImageResource(R.drawable.settings_ic_check)
                check.setColorFilter(if (key == null) white else Design.background(context))
                check.layoutParams = FrameLayout.LayoutParams(
                    Design.dp(context, 16),
                    Design.dp(context, 16),
                    Gravity.CENTER
                )
                cell.addView(check)
            }

            cell.setOnClickListener {
                val hex = if (key == null) null else hexOf(color)
                update { it.copy(accentColor = hex) }
                renderSwatches(draft ?: return@setOnClickListener)
            }
            (swatches.getChildAt(index / columns) as LinearLayout).addView(cell)
        }
    }

    /**
     * Every option is a real radio button in a 48dp row, so both the selected and the unselected
     * state are always visible (H9). The button drawable is a Material 3 radio: a 20dp ring with a
     * 10dp filled dot, never a double ring (L10).
     */
    private fun renderOptionGroup(
        container: LinearLayout,
        options: List<Pair<Int, String>>,
        selected: Int,
        onSelect: (Int) -> Unit
    ) {
        container.removeAllViews()
        val context = requireContext()
        options.forEach { (value, label) ->
            val row = LinearLayout(context)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.minimumHeight = Design.dp(context, 48)
            row.setPadding(Design.dp(context, 4), 0, Design.dp(context, 4), 0)
            row.background = selectableItemBackground(context)

            val radio = AppCompatRadioButton(context)
            radio.text = label
            radio.textSize = 14f
            radio.minHeight = Design.dp(context, 48)
            radio.setTextColor(Design.textPrimary(context))
            // One drawable instance per button: a shared state list would render every row with
            // the state of whichever radio changed last.
            radio.setButtonDrawable(radioDrawable(context))
            // The state list carries its own colors; a theme tint would collapse both states.
            radio.buttonTintList = null
            radio.isChecked = value == selected
            radio.setOnClickListener { onSelect(value) }

            row.addView(
                radio,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            container.addView(row)
        }
    }

    // M3 radio: 20dp ring + 10dp filled dot when checked, 20dp ring only when unchecked.
    private fun radioDrawable(context: Context): Drawable {
        val ringSize = Design.dp(context, 20)
        val dotSize = Design.dp(context, 10)
        val stroke = Design.dp(context, 2)
        val gap = Design.dp(context, 12)
        val accent = Design.accent(context)

        val ringOff = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
            setStroke(stroke, Design.borderStrong(context))
            setSize(ringSize, ringSize)
        }
        val ringOn = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
            setStroke(stroke, accent)
            setSize(ringSize, ringSize)
        }
        val dot = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accent)
            setSize(dotSize, dotSize)
        }
        val checked = LayerDrawable(arrayOf(ringOn, dot)).apply {
            setLayerSize(1, dotSize, dotSize)
            setLayerGravity(1, Gravity.CENTER)
        }

        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), InsetDrawable(checked, 0, 0, gap, 0))
            addState(intArrayOf(), InsetDrawable(ringOff, 0, 0, gap, 0))
        }
    }

    // Back to the app defaults for every field of this sheet; the user still confirms with "Save".
    private fun resetToDefaults() {
        val current = draft ?: return
        val reset = current.copy(
            displayName = null,
            accentColor = null,
            autoClearOverride = AUTO_CLEAR_USE_GLOBAL,
            alertModeOverride = ALERT_MODE_USE_GLOBAL
        )
        draft = reset
        render(reset)
    }

    private fun confirmUnsubscribe() {
        val current = draft ?: return
        val address = io.heckel.ntfy.util.subscriptionTopicShortUrl(current)
        val identity = current.displayName?.takeIf { it.isNotBlank() }?.let { "$it ($address)" } ?: address
        val confirmation = MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.channel_options_unsubscribe_confirm_title, identity))
            .setMessage(R.string.channel_options_unsubscribe_confirm_message)
            .setNegativeButton(R.string.channel_options_unsubscribe_confirm_negative, null)
            .setPositiveButton(R.string.channel_options_unsubscribe_confirm_positive) { _, _ ->
                unsubscribe(current)
            }
            .show()
        confirmation.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setTextColor(Design.danger(requireContext()))
        confirmation.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).setTextColor(Design.textSecondary(requireContext()))
    }

    private fun unsubscribe(subscription: Subscription) {
        val host = activity as? UnsubscribeHost
        if (host != null) {
            dismissAllowingStateLoss()
            host.onChannelOptionsUnsubscribe(subscription)
            return
        }
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { repository.removeSubscription(subscription) }
            dismissAllowingStateLoss()
        }
    }

    private fun save() {
        val current = draft ?: return
        val updated = current.copy(displayName = localDisplayName(displayNameField.text))
        val saveButton = requireView().findViewById<View>(R.id.channel_options_save)
        saveButton.isEnabled = false
        displayNameField.clearFocus()
        viewLifecycleOwner.lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { repository.updateChannelOptions(updated) }
            if (saved) (activity as? UnsubscribeHost)?.onChannelOptionsSaved(updated)
            dismissAllowingStateLoss()
        }
    }

    private fun update(change: (Subscription) -> Subscription) {
        val current = draft ?: return
        val updated = change(current)
        if (updated == current) return
        draft = updated
    }

    private fun hexOf(color: Int): String = String.format("#%06X", 0xFFFFFF and color)

    // Resolves ?android:attr/selectableItemBackground from the sheet theme
    private fun selectableItemBackground(context: Context): android.graphics.drawable.Drawable? {
        val typedValue = android.util.TypedValue()
        val resolved = context.theme.resolveAttribute(android.R.attr.selectableItemBackground, typedValue, true)
        if (!resolved) return null
        return ContextCompat.getDrawable(context, typedValue.resourceId)
    }

    private fun inputBackground(context: Context): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = Design.dp(context, 12).toFloat()
        setColor(Design.surfaceNested(context))
        setStroke(Design.dp(context, 1), Design.border(context))
    }

    companion object {
        const val TAG = "NtfyChannelOptionsSheet"
        private const val ARG_SUBSCRIPTION_ID = "subscriptionId"
        private const val ARG_EDIT_NAME = "editName"

        fun show(fragmentManager: FragmentManager, subscriptionId: Long, editName: Boolean = false) {
            if (fragmentManager.findFragmentByTag(TAG) != null) {
                return
            }
            val sheet = ChannelOptionsSheet()
            sheet.arguments = Bundle().apply {
                putLong(ARG_SUBSCRIPTION_ID, subscriptionId)
                putBoolean(ARG_EDIT_NAME, editName)
            }
            // commitAllowingStateLoss: showing must not crash if the activity already saved state
            fragmentManager.beginTransaction().add(sheet, TAG).commitAllowingStateLoss()
        }
    }
}
