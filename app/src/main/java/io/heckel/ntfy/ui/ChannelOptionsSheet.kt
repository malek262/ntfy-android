package io.heckel.ntfy.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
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
 * Per-channel customization bottom sheet. Every change is saved immediately.
 */
class ChannelOptionsSheet : BottomSheetDialogFragment() {
    private val repository by lazy { Repository.getInstance(requireContext()) }
    private var subscriptionId: Long = 0L
    private var subscription: Subscription? = null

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

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val view = inflater.inflate(R.layout.sheet_channel_options, container, false)
        displayNameField = view.findViewById(R.id.channel_options_display_name)
        swatches = view.findViewById(R.id.channel_options_swatches)
        autoClearOptions = view.findViewById(R.id.channel_options_auto_clear)
        alertModeOptions = view.findViewById(R.id.channel_options_alert_mode)
        topicView = view.findViewById(R.id.channel_options_topic)

        displayNameField.background = inputBackground(requireContext())
        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val topicCopy: TextView = view.findViewById(R.id.channel_options_topic_copy)
        topicCopy.setOnClickListener {
            val current = subscription ?: return@setOnClickListener
            val url = topicUrl(current.baseUrl, current.topic)
            copyToClipboard(requireContext(), getString(R.string.channel_options_topic_copy_label), url)
        }

        displayNameField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveDisplayName()
                displayNameField.clearFocus()
                true
            } else {
                false
            }
        }
        displayNameField.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                saveDisplayName()
            }
        }

        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { repository.getSubscription(subscriptionId) }
            if (loaded == null) {
                dismissAllowingStateLoss()
                return@launch
            }
            subscription = loaded
            render(loaded)
        }
    }

    override fun onDismiss(dialog: android.content.DialogInterface) {
        saveDisplayName()
        super.onDismiss(dialog)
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
        val accents = Design.channelAccents(context)
        val slate = androidx.core.content.ContextCompat.getColor(context, R.color.exec_accent_slate)

        // "Default" (null) plus the eight curated accents
        val entries = mutableListOf<Triple<String?, String, Int>>()
        entries.add(Triple(null, getString(R.string.channel_options_accent_default), slate))
        accents.forEach { accent -> entries.add(Triple(accent.key, accent.label, accent.color)) }

        entries.forEach { (key, label, color) ->
            val isSelected = if (key == null) {
                subscription.accentColor.isNullOrBlank()
            } else {
                subscription.accentColor?.equals(hexOf(color), ignoreCase = true) == true
            }
            val swatch = View(context)
            val size = Design.dp(context, 28)
            val params = LinearLayout.LayoutParams(size, size)
            params.marginEnd = Design.dp(context, 8)
            swatch.layoutParams = params
            swatch.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                when {
                    isSelected -> setStroke(Design.dp(context, 2), Design.textPrimary(context))
                    key == null -> setStroke(Design.dp(context, 1), Design.border(context))
                }
            }
            swatch.contentDescription = label
            swatch.setOnClickListener {
                val hex = if (key == null) null else hexOf(color)
                update { it.copy(accentColor = hex) }
                renderSwatches(subscription.copy(accentColor = hex))
            }
            swatches.addView(swatch)
        }
    }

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
            row.gravity = android.view.Gravity.CENTER_VERTICAL
            val horizontal = Design.dp(context, 4)
            val vertical = Design.dp(context, 10)
            row.setPadding(horizontal, vertical, horizontal, vertical)
            row.isClickable = true
            row.isFocusable = true
            row.background = selectableItemBackground(context)

            val text = TextView(context)
            text.text = label
            text.textSize = 14f
            text.setTextColor(Design.textPrimary(context))
            val textParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            row.addView(text, textParams)

            // Selected marker: quiet filled dot in the primary text color
            val dot = View(context)
            val dotSize = Design.dp(context, 10)
            val dotParams = LinearLayout.LayoutParams(dotSize, dotSize)
            dotParams.marginStart = Design.dp(context, 8)
            dot.layoutParams = dotParams
            dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Design.textPrimary(context))
            }
            dot.isVisible = value == selected
            dot.contentDescription = getString(R.string.channel_options_option_selected_description)
            row.addView(dot)

            row.setOnClickListener { onSelect(value) }
            container.addView(row)
        }
    }

    private fun saveDisplayName() {
        if (!this::displayNameField.isInitialized) return
        val current = subscription ?: return
        val text = displayNameField.text?.toString()?.trim().orEmpty()
        val newDisplayName = text.ifEmpty { null }
        if (newDisplayName == current.displayName) return
        update { it.copy(displayName = newDisplayName) }
    }

    private fun update(change: (Subscription) -> Subscription) {
        val current = subscription ?: return
        val updated = change(current)
        if (updated == current) return
        subscription = updated
        lifecycleScope.launch(Dispatchers.IO) {
            repository.updateSubscription(updated)
        }
    }

    private fun hexOf(color: Int): String = String.format("#%06X", 0xFFFFFF and color)

    // Resolves ?android:attr/selectableItemBackground from the sheet theme
    private fun selectableItemBackground(context: Context): android.graphics.drawable.Drawable? {
        val typedValue = android.util.TypedValue()
        val resolved = context.theme.resolveAttribute(android.R.attr.selectableItemBackground, typedValue, true)
        if (!resolved) return null
        return androidx.core.content.ContextCompat.getDrawable(context, typedValue.resourceId)
    }

    private fun inputBackground(context: Context): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = Design.dp(context, 10).toFloat()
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
