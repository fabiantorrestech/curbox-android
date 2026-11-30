package neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.notification_filter

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.NotificationFilterConfig
import neth.iecal.curbox.databinding.FragmentNotificationAppsBinding
import neth.iecal.curbox.databinding.ItemNotificationAppBinding
import neth.iecal.curbox.ui.activity.NotificationFilterActivity

/**
 * Every app in the app drawer. The checkbox covers the whole app: allowed apps, or in strip mode
 * the persistent section. Tapping an app opens its types and keywords, for picking only some.
 */
class NotificationAppsFragment : Fragment() {

    companion object {
        private const val ARG_STRIP = "strip"

        fun newInstance(stripMode: Boolean) = NotificationAppsFragment().apply {
            arguments = bundleOf(ARG_STRIP to stripMode)
        }
    }

    private var _binding: FragmentNotificationAppsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: NotificationFilterViewModel by activityViewModels()
    private lateinit var labels: AppLabels
    private val stripMode by lazy { requireArguments().getBoolean(ARG_STRIP) }

    /** Sorted once when the screen opens, so rows do not jump while you tick them. */
    private var apps: List<String> = emptyList()
    private var shown: List<String> = emptyList()
    private var filter = NotificationFilterConfig()
    private val adapter = AppAdapter()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentNotificationAppsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        labels = AppLabels(requireContext())
        val host = requireActivity() as NotificationFilterActivity
        binding.toolbar.setNavigationOnClickListener { host.close() }
        binding.toolbar.setTitle(if (stripMode) R.string.nf_apps_strip_title else R.string.nf_apps_title)
        binding.textIntro.setText(if (stripMode) R.string.nf_apps_strip_intro else R.string.nf_apps_intro)
        if (!stripMode) {
            binding.toolbar.menu.add(R.string.nf_use_suggested).setOnMenuItemClickListener {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.nf_use_suggested)
                    .setMessage(R.string.nf_use_suggested_confirm)
                    .setPositiveButton(R.string.proceed) { _, _ -> viewModel.applySuggested() }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
                true
            }
        }
        binding.recyclerApps.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerApps.adapter = adapter
        binding.inputSearch.doAfterTextChanged { applySearch() }

        viewLifecycleOwner.lifecycleScope.launch {
            filter = viewModel.configState.value.filter
            val installed = viewModel.launcherApps()
            apps = withContext(Dispatchers.Default) {
                installed.distinct().sortedWith(
                    compareByDescending<String> { isPicked(it) || hasCustom(it) }.thenBy { labels.labelOf(it).lowercase() }
                )
            }
            applySearch()
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.configState.collect {
                    filter = it.filter
                    adapter.notifyItemRangeChanged(0, shown.size)
                }
            }
        }
    }

    private fun applySearch() {
        val query = _binding?.inputSearch?.text?.toString()?.trim()?.lowercase().orEmpty()
        shown = if (query.isEmpty()) apps else apps.filter { labels.labelOf(it).lowercase().contains(query) }
        @Suppress("NotifyDataSetChanged")
        adapter.notifyDataSetChanged()
    }

    private fun isPicked(packageName: String): Boolean =
        if (stripMode) packageName in filter.stripEntries else packageName in filter.allowedApps

    /** Type rules, type keywords or app keywords set for this app. */
    private fun customCount(packageName: String): Int =
        filter.channelRules.count { it.packageName == packageName } +
            filter.keywordRules.count { it.packageName == packageName }

    private fun hasCustom(packageName: String): Boolean =
        if (stripMode) filter.stripEntries.any { it.startsWith("$packageName|") } else customCount(packageName) > 0

    private fun bindPill(view: android.widget.TextView, packageName: String) {
        val context = view.context
        if (stripMode) {
            val text = when {
                packageName in filter.stripEntries -> getString(R.string.nf_app_strip_all)
                hasCustom(packageName) -> getString(R.string.nf_app_strip_some)
                else -> null
            }
            view.isVisible = text != null
            view.text = text
            view.backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(view, com.google.android.material.R.attr.colorSecondaryContainer))
            view.setTextColor(MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnSecondaryContainer))
            return
        }
        // Curbox's own notifications come through unless a type rule says otherwise.
        val allowed = packageName in filter.allowedApps || packageName == context.packageName
        var text = getString(if (allowed) R.string.nf_rule_default_through else R.string.nf_rule_default_filtered)
        val custom = customCount(packageName)
        if (custom > 0) text += " · " + getString(R.string.nf_app_custom, custom)
        view.isVisible = true
        view.text = text
        val background = if (allowed) ContextCompat.getColor(context, R.color.nf_pill_allowed_bg)
        else MaterialColors.getColor(view, com.google.android.material.R.attr.colorErrorContainer)
        val foreground = if (allowed) ContextCompat.getColor(context, R.color.nf_pill_allowed_fg)
        else MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnErrorContainer)
        view.backgroundTintList = ColorStateList.valueOf(background)
        view.setTextColor(foreground)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private inner class AppAdapter : RecyclerView.Adapter<AppAdapter.Holder>() {

        inner class Holder(val row: ItemNotificationAppBinding) : RecyclerView.ViewHolder(row.root)

        override fun getItemCount() = shown.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemNotificationAppBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val packageName = shown[position]
            with(holder.row) {
                imageAppIcon.setImageDrawable(labels.iconOf(packageName))
                textAppName.text = labels.labelOf(packageName)
                bindPill(textPill, packageName)
                // Curbox itself is always allowed as a whole; tap it to filter single types.
                checkApp.isVisible = stripMode || packageName != requireContext().packageName
                checkApp.setOnCheckedChangeListener(null)
                checkApp.isChecked = isPicked(packageName)
                checkApp.setOnCheckedChangeListener { _, isChecked ->
                    if (stripMode) viewModel.setAppInStrip(packageName, isChecked)
                    else viewModel.setAppAllowed(packageName, isChecked)
                }
                root.setOnClickListener {
                    (requireActivity() as NotificationFilterActivity).openAppTypes(packageName)
                }
            }
        }
    }
}
