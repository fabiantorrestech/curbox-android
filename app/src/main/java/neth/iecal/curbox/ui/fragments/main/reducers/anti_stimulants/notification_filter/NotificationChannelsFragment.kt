package neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.notification_filter

import android.app.NotificationManager
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.R
import neth.iecal.curbox.data.db.notificationfilter.ChannelTotal
import neth.iecal.curbox.data.models.NotificationFilterConfig
import neth.iecal.curbox.databinding.FragmentNotificationChannelsBinding
import neth.iecal.curbox.databinding.ItemNotificationChannelBinding
import neth.iecal.curbox.ui.activity.NotificationFilterActivity

/**
 * Every app and notification type seen in the last 7 days, busiest first, with a rule per type.
 * Also exports all stored counts as a CSV file.
 */
class NotificationChannelsFragment : Fragment() {

    private var _binding: FragmentNotificationChannelsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: NotificationFilterViewModel by activityViewModels()
    private lateinit var labels: AppLabels
    private val adapter = ChannelAdapter()
    private var filterConfig = NotificationFilterConfig()

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> uri?.let(::exportTo) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentNotificationChannelsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        labels = AppLabels(requireContext())
        binding.toolbar.setNavigationOnClickListener { (requireActivity() as NotificationFilterActivity).close() }
        binding.toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.actionExport) {
                exportLauncher.launch("curbox-notification-counts.csv")
                true
            } else {
                false
            }
        }
        binding.recyclerChannels.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerChannels.adapter = adapter

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.channelTotals.combine(viewModel.configState) { totals, config -> totals to config.filter }
                    .collect { (totals, filter) ->
                        filterConfig = filter
                        adapter.submitList(totals)
                        adapter.notifyItemRangeChanged(0, totals.size)
                        binding.textEmpty.isVisible = totals.isEmpty()
                    }
            }
        }
    }

    private fun showRuleDialog(total: ChannelTotal) {
        NotificationTypeDialog(this, viewModel, labels)
            .show(total.packageName, total.channelId, channelName(total), total, showAllTypesButton = true)
    }

    private fun channelName(total: ChannelTotal): String =
        total.channelName.ifEmpty { total.channelId.ifEmpty { getString(R.string.nf_channel_unnamed) } }

    private fun exportTo(uri: Uri) {
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val ok = runCatching {
                val counts = viewModel.allCounts()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { out ->
                        out.write("day,app,package,channel_id,channel_name,importance,new,updates,filtered\n")
                        counts.forEach { c ->
                            val row = listOf(
                                c.day, labels.labelOf(c.packageName), c.packageName, c.channelId, c.channelName,
                                c.importance.toString(), c.newCount.toString(), c.updateCount.toString(),
                                c.filteredCount.toString()
                            ).joinToString(",") { csv(it) }
                            out.write(row)
                            out.write("\n")
                        }
                    } ?: error("no output stream")
                }
            }.isSuccess
            Toast.makeText(context, if (ok) R.string.nf_export_done else R.string.nf_export_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun csv(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' }) "\"" + value.replace("\"", "\"\"") + "\"" else value

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private inner class ChannelAdapter : ListAdapter<ChannelTotal, ChannelAdapter.Holder>(Diff) {

        inner class Holder(val row: ItemNotificationChannelBinding) : RecyclerView.ViewHolder(row.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemNotificationChannelBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val total = getItem(position)
            with(holder.row) {
                imageAppIcon.setImageDrawable(labels.iconOf(total.packageName))
                textChannel.text = channelName(total)
                val sound = getString(
                    if (total.importance >= NotificationManager.IMPORTANCE_DEFAULT) R.string.nf_makes_sound else R.string.nf_silent
                )
                textApp.text = "${labels.labelOf(total.packageName)} · $sound"
                textCounts.text = getString(R.string.nf_channel_counts, total.newCount, total.updateCount, total.filteredCount)
                NotificationTypePill.bind(textRule, filterConfig, labels, total.packageName, total.channelId, channelName(total))
                root.setOnClickListener { showRuleDialog(total) }
            }
        }
    }

    private object Diff : DiffUtil.ItemCallback<ChannelTotal>() {
        override fun areItemsTheSame(a: ChannelTotal, b: ChannelTotal) =
            a.packageName == b.packageName && a.channelId == b.channelId
        override fun areContentsTheSame(a: ChannelTotal, b: ChannelTotal) = a == b
    }
}
