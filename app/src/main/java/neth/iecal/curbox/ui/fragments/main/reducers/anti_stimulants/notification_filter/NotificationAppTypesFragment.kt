package neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.notification_filter

import android.app.NotificationManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import neth.iecal.curbox.R
import neth.iecal.curbox.data.db.notificationfilter.ChannelTotal
import neth.iecal.curbox.data.models.NotificationFilterConfig
import neth.iecal.curbox.databinding.FragmentNotificationAppTypesBinding
import neth.iecal.curbox.databinding.ItemNotificationChannelBinding
import neth.iecal.curbox.ui.activity.NotificationFilterActivity

/**
 * Every type of notification Curbox has seen from one app, types added by name, and keywords for
 * the whole app. Curbox can only act on types it has seen, or on names typed in here.
 */
class NotificationAppTypesFragment : Fragment() {

    companion object {
        private const val ARG_PACKAGE = "package"

        fun newInstance(packageName: String) = NotificationAppTypesFragment().apply {
            arguments = bundleOf(ARG_PACKAGE to packageName)
        }
    }

    private var _binding: FragmentNotificationAppTypesBinding? = null
    private val binding get() = _binding!!

    private val viewModel: NotificationFilterViewModel by activityViewModels()
    private lateinit var labels: AppLabels
    private lateinit var keywordEditor: KeywordEditor
    private val packageName by lazy { requireArguments().getString(ARG_PACKAGE).orEmpty() }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentNotificationAppTypesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        labels = AppLabels(requireContext())
        binding.toolbar.title = labels.labelOf(packageName)
        binding.toolbar.setNavigationOnClickListener { (requireActivity() as NotificationFilterActivity).close() }

        val appKeywords = viewModel.configState.value.filter.keywordsFor(packageName, "")
        keywordEditor = KeywordEditor(
            binding.appKeywords,
            appKeywords?.allowKeywords.orEmpty(),
            appKeywords?.filterKeywords.orEmpty()
        )
        binding.btnSaveKeywords.setOnClickListener {
            viewModel.setAppKeywords(packageName, keywordEditor.allowKeywords(), keywordEditor.filterKeywords())
            Toast.makeText(requireContext(), R.string.nf_keywords_saved, Toast.LENGTH_SHORT).show()
        }
        binding.btnAddByName.setOnClickListener { showNameRuleDialog(null) }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.storedTotals.combine(viewModel.configState) { totals, config -> totals to config.filter }
                    .collect { (totals, filter) -> render(totals.filter { it.packageName == packageName }, filter) }
            }
        }
    }

    private fun render(totals: List<ChannelTotal>, filter: NotificationFilterConfig) {
        binding.seenContainer.removeAllViews()
        binding.textNoneSeen.isVisible = totals.isEmpty()
        totals.forEach { total ->
            val row = ItemNotificationChannelBinding.inflate(layoutInflater, binding.seenContainer, false)
            val name = channelName(total)
            row.imageAppIcon.isVisible = false
            row.textChannel.text = name
            val sound = getString(
                if (total.importance >= NotificationManager.IMPORTANCE_DEFAULT) R.string.nf_makes_sound else R.string.nf_silent
            )
            row.textApp.text = sound
            row.textCounts.text = getString(R.string.nf_channel_counts, total.newCount, total.updateCount, total.filteredCount)
            NotificationTypePill.bind(row.textRule, filter, labels, packageName, total.channelId, name)
            row.root.setOnClickListener {
                NotificationTypeDialog(this, viewModel, labels)
                    .show(packageName, total.channelId, name, total, showAllTypesButton = false)
            }
            binding.seenContainer.addView(row.root)
        }

        binding.byNameContainer.removeAllViews()
        filter.channelRules
            .filter { it.packageName == packageName && it.channelId.isEmpty() }
            .forEach { rule ->
                val row = ItemNotificationChannelBinding.inflate(layoutInflater, binding.byNameContainer, false)
                row.imageAppIcon.isVisible = false
                row.textChannel.text = rule.channelName
                row.textApp.text = getString(R.string.nf_added_by_name)
                row.textCounts.isVisible = false
                NotificationTypePill.bind(row.textRule, filter, labels, packageName, "", rule.channelName)
                row.root.setOnClickListener { showNameRuleDialog(rule.channelName) }
                binding.byNameContainer.addView(row.root)
            }
    }

    /** Add a type by name ([existingName] null), or change or remove one added before. */
    private fun showNameRuleDialog(existingName: String?) {
        val context = requireContext()
        val input = EditText(context).apply {
            hint = getString(R.string.nf_add_by_name_hint)
            setSingleLine()
            existingName?.let { setText(it) }
            isEnabled = existingName == null
        }
        val container = android.widget.FrameLayout(context).apply {
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
        }
        val builder = MaterialAlertDialogBuilder(context)
            .setTitle(existingName ?: getString(R.string.nf_add_by_name))
            .setView(container)
            .setPositiveButton(R.string.nf_rule_dialog_allow) { _, _ ->
                viewModel.setNameRule(packageName, input.text.toString(), allow = true)
            }
            .setNegativeButton(R.string.nf_rule_dialog_filter) { _, _ ->
                viewModel.setNameRule(packageName, input.text.toString(), allow = false)
            }
        if (existingName != null) {
            builder.setNeutralButton(R.string.nf_remove) { _, _ ->
                viewModel.setNameRule(packageName, existingName, allow = null)
            }
        }
        builder.show()
    }

    private fun channelName(total: ChannelTotal): String =
        total.channelName.ifEmpty { total.channelId.ifEmpty { getString(R.string.nf_channel_unnamed) } }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
