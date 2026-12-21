package io.heckel.ntfy.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.radiobutton.MaterialRadioButton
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

    private lateinit var displayNameField: EditText
    private lateinit var swatches: LinearLayout
    private lateinit var autoClearOptions: LinearLayout
    private lateinit var alertModeOptions: LinearLayout
    private lateinit var topicView: TextView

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

        displayNameField.background = inputBackground(requireContext())
        view.findViewById<View>(R.id.channel_options_cancel).setOnClickListener { dismissAllowingStateLoss() }
        view.findViewById<View>(R.id.channel_options_save).setOnClickListener { save() }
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

        displayNameField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                displayNameField.clearFocus()
                true
            } else {
                false
            }
        }

        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { repository.getSubscription(subscriptionId) }
            if (loaded == null) {
                dismissAllowingStateLoss()
                return@launch
            }
            draft = loaded
            render(loaded)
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
        renderOptionGroup(
            container = autoClearOptions,
            options = listOf(
                AUTO_CLEAR_USE_GLOBAL to getString(R.string.channel_options_auto_clear_global),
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
        renderOptionGroup(
            container = alertModeOptions,
            options = listOf(
                ALERT_MODE_USE_GLOBAL to getString(R.string.channel_options_alert_mode_global),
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

    private fun renderSwatches(subscription: Subscription) {
        swatches.removeAllViews()
        val context = requireContext()

        // "Default" (null) plus the eight curated accents
        val entries = mutableListOf<Triple<String?, String, Int>>()
        entries.add(Triple(null, getString(R.string.channel_options_accent_default), Color.TRANSPARENT))
        Design.channelAccents(context).forEach { accent ->
            entries.add(Triple(accent.key, accent.label, accent.color))
        }

        entries.forEach { (key, label, color) ->
            val isSelected = if (key == null) {
                subscription.accentColor.isNullOrBlank()
            } else {
                subscription.accentColor?.equals(hexOf(color), ignoreCase = true) == true
            }

            // 48dp touch target holding a 28dp swatch and, when selected, a check overlay
            val cell = FrameLayout(context)
            cell.layoutParams = LinearLayout.LayoutParams(
                Design.dp(context, 48),
                Design.dp(context, 48)
            )
            cell.isClickable = true
            cell.isFocusable = true
            cell.background = selectableItemBackground(context)
            cell.contentDescription = if (isSelected) {
                "$label, ${getString(R.string.channel_options_option_selected_description)}"
            } else {
                label
            }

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
                val check = ImageView(context)
                check.setImageResource(R.drawable.settings_ic_check)
                check.setColorFilter(
                    if (key == null || isLight(color)) {
                        ContextCompat.getColor(context, R.color.exec_on_accent_strong)
                    } else {
                        ContextCompat.getColor(context, R.color.exec_white)
                    }
                )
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
            swatches.addView(cell)
        }
    }

    /**
     * Every option is a real radio button in a 48dp row, so both the selected and the unselected
     * state are always visible (H9).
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
            row.isClickable = true
            row.isFocusable = true
            row.background = selectableItemBackground(context)

            val radio = MaterialRadioButton(context)
            radio.text = label
            radio.textSize = 14f
            radio.setTextColor(Design.textPrimary(context))
            // Explicit tint wins over the Material theme colors, so the unselected ring stays visible
            radio.buttonTintList = radioTint(context)
            radio.isChecked = value == selected
            radio.setOnClickListener { onSelect(value) }

            row.addView(
                radio,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    Design.dp(context, 48)
                )
            )
            row.setOnClickListener { onSelect(value) }
            container.addView(row)
        }
    }

    private fun radioTint(context: Context): ColorStateList = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(Design.accent(context), Design.borderStrong(context))
    )

    private fun save() {
        val current = draft ?: return
        val text = displayNameField.text?.toString()?.trim().orEmpty()
        val updated = current.copy(displayName = text.ifEmpty { null })
        draft = updated
        displayNameField.clearFocus()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { repository.updateSubscription(updated) }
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

    // Relative luminance of an opaque color, enough to pick a legible check overlay color
    private fun isLight(color: Int): Boolean {
        val r = Color.red(color) / 255.0
        val g = Color.green(color) / 255.0
        val b = Color.blue(color) / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b > 0.4
    }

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

        fun show(fragmentManager: FragmentManager, subscriptionId: Long) {
            if (fragmentManager.findFragmentByTag(TAG) != null) {
                return
            }
            val sheet = ChannelOptionsSheet()
            sheet.arguments = Bundle().apply { putLong(ARG_SUBSCRIPTION_ID, subscriptionId) }
            // commitAllowingStateLoss: showing must not crash if the activity already saved state
            fragmentManager.beginTransaction().add(sheet, TAG).commitAllowingStateLoss()
        }
    }
}
