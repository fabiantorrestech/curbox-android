package neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.notification_filter

import android.app.NotificationManager
import android.content.res.ColorStateList
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import neth.iecal.curbox.R
import neth.iecal.curbox.data.db.notificationfilter.ChannelTotal
import neth.iecal.curbox.data.models.NotificationFilterConfig
import neth.iecal.curbox.databinding.DialogNotificationChannelRuleBinding
import neth.iecal.curbox.databinding.ViewNotificationKeywordsBinding
import neth.iecal.curbox.ui.activity.NotificationFilterActivity

/**
 * The popup for one type of notification, used by the types list, the app types screen, and a
 * long press in the filtered list: its rule, whether it gets through while blocked, and keywords.
 */
class NotificationTypeDialog(
    private val fragment: Fragment,
    private val viewModel: NotificationFilterViewModel,
    private val labels: AppLabels
) {

    /**
     * [total] is what Curbox counted for the type, or null when it has not been seen lately.
     * [showAllTypesButton] is false on the app types screen, which already shows them all.
     */
    fun show(
        packageName: String,
        channelId: String,
        channelName: String,
        total: ChannelTotal?,
        showAllTypesButton: Boolean
    ) {
        val context = fragment.requireContext()
        val config = viewModel.configState.value.filter
        val dialogBinding = DialogNotificationChannelRuleBinding.inflate(fragment.layoutInflater)

        dialogBinding.textDetails.text = if (total == null) {
            context.getString(R.string.nf_type_details_unseen)
        } else {
            val sound = context.getString(
                if (total.importance >= NotificationManager.IMPORTANCE_DEFAULT) R.string.nf_makes_sound else R.string.nf_silent
            )
            context.getString(R.string.nf_type_details, sound, total.importance, total.newCount, total.filteredCount)
        }

        val rule = config.ruleFor(packageName, channelId)
        dialogBinding.radioRule.check(
            when (rule?.allow) {
                true -> R.id.radioAllow
                false -> R.id.radioFilter
                null -> R.id.radioDefault
            }
        )
        val entry = NotificationFilterConfig.entryFor(packageName, channelId)
        dialogBinding.checkWhileBlocked.isChecked = entry in config.blockedAllowThrough
        dialogBinding.checkWhileBlocked.isVisible = config.filterBlockedApps
        dialogBinding.checkStrip.isChecked = entry in config.stripEntries

        val keywords = config.keywordsFor(packageName, channelId)
        val editor = KeywordEditor(dialogBinding.keywordsEditor, keywords?.allowKeywords.orEmpty(), keywords?.filterKeywords.orEmpty())

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("${labels.labelOf(packageName)}: $channelName")
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.nf_save) { _, _ ->
                val choice = when (dialogBinding.radioRule.checkedRadioButtonId) {
                    R.id.radioAllow -> true
                    R.id.radioFilter -> false
                    else -> null
                }
                viewModel.setTypeSettings(
                    packageName, channelId, choice, dialogBinding.checkWhileBlocked.isChecked,
                    editor.allowKeywords(), editor.filterKeywords(), dialogBinding.checkStrip.isChecked
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .show()

        dialogBinding.btnAllTypes.isVisible = showAllTypesButton
        dialogBinding.btnAllTypes.setOnClickListener {
            dialog.dismiss()
            (fragment.requireActivity() as NotificationFilterActivity).openAppTypes(packageName)
        }
    }
}

/** Two editable lists of words shown as chips: words that let a notification through, and words that filter it. */
class KeywordEditor(
    private val binding: ViewNotificationKeywordsBinding,
    allow: List<String>,
    filter: List<String>
) {
    private val allow = allow.toMutableList()
    private val filter = filter.toMutableList()

    init {
        setUp(binding.inputAllow, binding.chipsAllow, this.allow)
        setUp(binding.inputFilter, binding.chipsFilter, this.filter)
    }

    /** Includes a word still being typed, so Save does not lose it. */
    fun allowKeywords(): List<String> = allow + pending(binding.inputAllow)

    fun filterKeywords(): List<String> = filter + pending(binding.inputFilter)

    private fun pending(input: EditText): List<String> =
        listOfNotNull(input.text.toString().trim().takeIf { it.isNotEmpty() })

    private fun setUp(input: EditText, chips: ChipGroup, words: MutableList<String>) {
        render(chips, words)
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
            val word = input.text.toString().trim()
            if (word.isNotEmpty() && words.none { it.equals(word, ignoreCase = true) }) {
                words += word
                render(chips, words)
            }
            input.text.clear()
            true
        }
    }

    private fun render(chips: ChipGroup, words: MutableList<String>) {
        chips.removeAllViews()
        words.forEach { word ->
            chips.addView(Chip(chips.context).apply {
                text = word
                isCloseIconVisible = true
                setOnCloseIconClickListener {
                    words.remove(word)
                    render(chips, words)
                }
            })
        }
    }
}

/** Fills a rule pill: green when the type gets through, red when it is filtered. */
object NotificationTypePill {

    fun bind(
        view: TextView,
        config: NotificationFilterConfig,
        labels: AppLabels,
        packageName: String,
        channelId: String,
        channelName: String
    ) {
        val context = view.context
        val rule = if (channelId.isEmpty()) {
            config.matchingRule(packageName, null, null, channelName)
        } else {
            config.ruleFor(packageName, channelId)
        }
        val allowed = rule?.allow ?: (packageName in config.allowedApps || !labels.hasLauncherEntry(packageName) || packageName == context.packageName)
        var text = context.getString(
            when {
                rule?.allow == true -> R.string.nf_rule_always_allow
                rule?.allow == false -> R.string.nf_rule_always_filter
                allowed -> R.string.nf_rule_default_through
                else -> R.string.nf_rule_default_filtered
            }
        )
        val keywords = config.keywordsFor(packageName, channelId)
        if (channelId.isNotEmpty() && keywords != null) text += context.getString(R.string.nf_rule_keywords)
        if (channelId.isNotEmpty() && NotificationFilterConfig.entryFor(packageName, channelId) in config.blockedAllowThrough) {
            text += context.getString(R.string.nf_rule_while_blocked)
        }
        view.text = text
        val background = if (allowed) {
            ContextCompat.getColor(context, R.color.nf_pill_allowed_bg)
        } else {
            MaterialColors.getColor(view, com.google.android.material.R.attr.colorErrorContainer)
        }
        val foreground = if (allowed) {
            ContextCompat.getColor(context, R.color.nf_pill_allowed_fg)
        } else {
            MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnErrorContainer)
        }
        view.backgroundTintList = ColorStateList.valueOf(background)
        view.setTextColor(foreground)
    }
}
