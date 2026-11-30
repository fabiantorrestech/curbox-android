package neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.notification_filter

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import neth.iecal.curbox.R
import neth.iecal.curbox.blockers.NotificationFilter
import neth.iecal.curbox.data.db.notificationfilter.FilteredNotificationEntity
import neth.iecal.curbox.data.db.notificationfilter.StripNotificationEntity
import neth.iecal.curbox.databinding.FragmentFilteredNotificationsBinding
import neth.iecal.curbox.databinding.ItemFilteredNotificationBinding
import neth.iecal.curbox.databinding.ItemStripNotificationBinding
import neth.iecal.curbox.ui.activity.NotificationFilterActivity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** The list of filtered notifications, newest first. Tap to open, swipe to clear. */
class FilteredNotificationsFragment : Fragment() {

    private var _binding: FragmentFilteredNotificationsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: NotificationFilterViewModel by activityViewModels()
    private lateinit var labels: AppLabels
    private val adapter = FilteredAdapter()
    private val stripAdapter = StripAdapter()
    /** The persistent section starts folded, showing only how many it holds. */
    private var stripExpanded = false
    private var stripCount = 0
    private var totals: List<neth.iecal.curbox.data.db.notificationfilter.ChannelTotal> = emptyList()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentFilteredNotificationsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        labels = AppLabels(requireContext())
        val host = requireActivity() as NotificationFilterActivity
        binding.toolbar.setNavigationOnClickListener { host.close() }
        binding.toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.actionSettings) {
                host.open(NotificationFilterActivity.SCREEN_SETTINGS)
                true
            } else {
                false
            }
        }

        binding.recyclerFiltered.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerFiltered.adapter = adapter
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = false
            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                adapter.currentList.getOrNull(viewHolder.adapterPosition)?.let { viewModel.delete(it.id) }
            }
            override fun onChildDraw(
                c: android.graphics.Canvas, rv: RecyclerView, vh: RecyclerView.ViewHolder,
                dX: Float, dY: Float, actionState: Int, isCurrentlyActive: Boolean
            ) {
                // Only the foreground slides, so the delete background shows behind it.
                (vh as FilteredAdapter.Holder).row.rowForeground.translationX = dX
            }
            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                (vh as FilteredAdapter.Holder).row.rowForeground.translationX = 0f
            }
        }).attachToRecyclerView(binding.recyclerFiltered)

        binding.recyclerStrip.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerStrip.adapter = stripAdapter
        binding.stripHeader.setOnClickListener {
            stripExpanded = !stripExpanded
            renderStripHeader()
        }

        binding.btnClearAll.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setMessage(R.string.nf_clear_all_confirm)
                .setPositiveButton(R.string.nf_clear) { _, _ -> viewModel.clearAll() }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.storedTotals.collect { totals = it }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.strip.combine(viewModel.configState) { items, config ->
                    // Only apps and types still picked; others come back to the shade soon.
                    items.filter { config.filter.isActive && config.filter.isInStrip(it.packageName, it.channelId) }
                }.collect { items ->
                    stripAdapter.submitList(items)
                    stripCount = items.size
                    binding.stripSection.isVisible = items.isNotEmpty()
                    renderStripHeader()
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.filtered.combine(viewModel.configState) { list, config -> list to config.filter }
                    .collect { (list, filter) ->
                        val isActive = filter.isActive
                        adapter.submitList(list)
                        binding.textEmpty.isVisible = list.isEmpty()
                        binding.textEmpty.setText(if (isActive) R.string.nf_list_empty else R.string.nf_list_off)
                        binding.btnClearAll.isEnabled = list.isNotEmpty()
                        // Seeing the list counts as reading it, unless the count should wait for
                        // each entry to be opened or cleared.
                        if (filter.resetCountOnOpen && list.any { !it.isRead }) viewModel.markAllRead()
                    }
            }
        }
    }

    private fun open(entry: FilteredNotificationEntity) =
        open(entry.key, entry.packageName) { viewModel.delete(entry.id) }

    /**
     * Asks the listener for the notification's own tap action, then opens it from this screen.
     * [onOpened] runs once something opened.
     */
    private fun open(key: String, packageName: String, onOpened: () -> Unit) {
        val context = requireContext().applicationContext
        val request = Intent(NotificationFilter.ACTION_GET_TAP_ACTION)
            .setPackage(context.packageName)
            .putExtra(NotificationFilter.EXTRA_KEY, key)
        context.sendOrderedBroadcast(
            request,
            null,
            object : BroadcastReceiver() {
                override fun onReceive(receiverContext: Context, intent: Intent) {
                    @Suppress("DEPRECATION")
                    val tapAction = if (resultCode == Activity.RESULT_OK) {
                        getResultExtras(true).getParcelable<PendingIntent>(NotificationFilter.EXTRA_TAP_ACTION)
                    } else {
                        null
                    }
                    launch(packageName, tapAction, onOpened)
                }
            },
            Handler(Looper.getMainLooper()),
            Activity.RESULT_CANCELED,
            null,
            null
        )
    }

    private fun launch(packageName: String, tapAction: PendingIntent?, onOpened: () -> Unit) {
        val activity = activity ?: return
        if (tapAction != null) {
            try {
                val options = ActivityOptions.makeBasic()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    @Suppress("DEPRECATION")
                    options.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                }
                tapAction.send(activity, 0, null, null, null, null, options.toBundle())
                onOpened()
                return
            } catch (e: Exception) {
                // Cancelled by the app; open the app instead.
            }
        }
        val launchIntent = activity.packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            Toast.makeText(activity, R.string.nf_cannot_open, Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(launchIntent)
        Toast.makeText(activity, R.string.nf_open_failed, Toast.LENGTH_SHORT).show()
        onOpened()
    }

    /** Long press: set a rule or keywords for the type this notification came from. */
    private fun showTypeDialog(entry: FilteredNotificationEntity) {
        val total = totals.find { it.packageName == entry.packageName && it.channelId == entry.channelId }
        val name = total?.channelName.orEmpty().ifEmpty { entry.channelId.ifEmpty { getString(R.string.nf_channel_unnamed) } }
        NotificationTypeDialog(this, viewModel, labels)
            .show(entry.packageName, entry.channelId, name, total, showAllTypesButton = true)
    }

    private fun formatTime(ms: Long): String {
        val then = Calendar.getInstance().apply { timeInMillis = ms }
        val today = Calendar.getInstance()
        val time = SimpleDateFormat("h:mm a", Locale.getDefault()).format(then.time)
        val yesterday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        return when {
            sameDay(then, today) -> "${getString(R.string.nf_today)} $time"
            sameDay(then, yesterday) -> "${getString(R.string.nf_yesterday)} $time"
            else -> SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(then.time)
        }
    }

    private fun sameDay(a: Calendar, b: Calendar) =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private inner class FilteredAdapter : ListAdapter<FilteredNotificationEntity, FilteredAdapter.Holder>(Diff) {

        inner class Holder(val row: ItemFilteredNotificationBinding) : RecyclerView.ViewHolder(row.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemFilteredNotificationBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val entry = getItem(position)
            with(holder.row) {
                rowForeground.translationX = 0f
                textAppName.text = labels.labelOf(entry.packageName)
                textTime.text = formatTime(entry.postedAtMs)
                textTitle.text = entry.title.ifEmpty { labels.labelOf(entry.packageName) }
                textBody.text = entry.text.ifEmpty { getString(R.string.nf_no_text) }
                rowForeground.setOnClickListener { open(entry) }
                rowForeground.setOnLongClickListener {
                    showTypeDialog(entry)
                    true
                }
            }
        }
    }

    private fun renderStripHeader() {
        val binding = _binding ?: return
        binding.textStripTitle.text = getString(R.string.nf_strip_title_count, stripCount)
        binding.recyclerStrip.isVisible = stripExpanded
        binding.imageStripChevron.rotation = if (stripExpanded) 90f else 0f
        binding.stripHeader.contentDescription = getString(
            if (stripExpanded) R.string.nf_strip_collapse else R.string.nf_strip_expand
        )
    }

    private fun showStripMenu(item: StripNotificationEntity) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(labels.labelOf(item.packageName))
            .setMessage(R.string.nf_strip_remove_message)
            .setPositiveButton(R.string.nf_strip_remove) { _, _ -> viewModel.removeFromStrip(item.packageName) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** The persistent section: one slim row per ongoing notification kept out of the shade. */
    private inner class StripAdapter : ListAdapter<StripNotificationEntity, StripAdapter.Holder>(StripDiff) {

        inner class Holder(val row: ItemStripNotificationBinding) : RecyclerView.ViewHolder(row.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ItemStripNotificationBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = getItem(position)
            with(holder.row) {
                imageStripIcon.setImageDrawable(labels.iconOf(item.packageName))
                val app = labels.labelOf(item.packageName)
                val content = listOf(item.title, item.text).filter { it.isNotBlank() }.joinToString(" · ")
                textStrip.text = if (content.isEmpty()) app else "$app: $content"
                stripRoot.setOnClickListener { open(item.key, item.packageName) {} }
                stripRoot.setOnLongClickListener {
                    showStripMenu(item)
                    true
                }
            }
        }
    }

    private object StripDiff : DiffUtil.ItemCallback<StripNotificationEntity>() {
        override fun areItemsTheSame(a: StripNotificationEntity, b: StripNotificationEntity) = a.key == b.key
        override fun areContentsTheSame(a: StripNotificationEntity, b: StripNotificationEntity) = a == b
    }

    private object Diff : DiffUtil.ItemCallback<FilteredNotificationEntity>() {
        override fun areItemsTheSame(a: FilteredNotificationEntity, b: FilteredNotificationEntity) = a.id == b.id
        override fun areContentsTheSame(a: FilteredNotificationEntity, b: FilteredNotificationEntity) = a == b
    }
}
