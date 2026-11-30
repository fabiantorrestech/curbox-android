package neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.notification_filter

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import kotlinx.coroutines.launch
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.NotificationFilterConfig
import neth.iecal.curbox.data.models.ScheduledNotificationsConfig
import neth.iecal.curbox.databinding.FragmentNotificationFilterSettingsBinding
import neth.iecal.curbox.ui.activity.NotificationFilterActivity
import neth.iecal.curbox.ui.activity.SelectAppsActivity
import java.text.DateFormatSymbols
import java.util.Calendar

class NotificationFilterSettingsFragment : Fragment() {

    private var _binding: FragmentNotificationFilterSettingsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: NotificationFilterViewModel by activityViewModels()
    private var isUpdatingFromViewModel = false
    private var lastHoldActive = false

    private val selectAllowThroughLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != AppCompatActivity.RESULT_OK) return@registerForActivityResult
        val apps = result.data?.getStringArrayListExtra("SELECTED_APPS") ?: return@registerForActivityResult
        viewModel.updateFilter { filter ->
            // Channel entries stay; app entries are replaced by the new pick.
            val channelEntries = filter.blockedAllowThrough.filter { it.contains('|') }
            filter.copy(blockedAllowThrough = (channelEntries + apps).distinct())
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentNotificationFilterSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.toolbar.setNavigationOnClickListener { (requireActivity() as NotificationFilterActivity).close() }

        binding.switchIsActive.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingFromViewModel) return@setOnCheckedChangeListener
            if (isChecked && !hasNotificationAccess()) {
                binding.switchIsActive.isChecked = false
                askForNotificationAccess()
                return@setOnCheckedChangeListener
            }
            if (isChecked && lastHoldActive) {
                Toast.makeText(requireContext(), R.string.nf_hold_turned_off, Toast.LENGTH_LONG).show()
            }
            viewModel.setActive(isChecked)
        }
        binding.switchResetCount.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingFromViewModel) viewModel.updateFilter { it.copy(resetCountOnOpen = isChecked) }
        }
        binding.switchHideOngoing.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingFromViewModel) viewModel.updateFilter { it.copy(hideOngoing = isChecked) }
        }
        binding.switchFilterBlocked.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingFromViewModel) viewModel.updateFilter { it.copy(filterBlockedApps = isChecked) }
        }

        binding.btnAllowAccess.setOnClickListener { openNotificationAccessSettings() }
        binding.btnOpenList.setOnClickListener {
            (requireActivity() as NotificationFilterActivity).open(NotificationFilterActivity.SCREEN_LIST)
        }
        binding.btnChannels.setOnClickListener {
            (requireActivity() as NotificationFilterActivity).open(NotificationFilterActivity.SCREEN_CHANNELS)
        }
        binding.btnSelectApps.setOnClickListener {
            (requireActivity() as NotificationFilterActivity).openApps(stripMode = false)
        }
        binding.btnStripApps.setOnClickListener {
            (requireActivity() as NotificationFilterActivity).openApps(stripMode = true)
        }
        binding.btnBlockedAllowThrough.setOnClickListener {
            val apps = viewModel.configState.value.filter.blockedAllowThrough.filterNot { it.contains('|') }
            selectAllowThroughLauncher.launch(
                Intent(requireContext(), SelectAppsActivity::class.java)
                    .putStringArrayListExtra("PRE_SELECTED_APPS", ArrayList(apps))
            )
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.configState.collect(::render) }
                launch { viewModel.hasPendingChange.collect { binding.textPending.isVisible = it } }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateAccessCard()
    }

    private fun render(config: ScheduledNotificationsConfig) {
        val filter = config.filter
        lastHoldActive = config.isActive
        isUpdatingFromViewModel = true
        binding.switchIsActive.isChecked = filter.isActive
        binding.switchResetCount.isChecked = filter.resetCountOnOpen
        binding.switchHideOngoing.isChecked = filter.hideOngoing
        binding.switchFilterBlocked.isChecked = filter.filterBlockedApps
        isUpdatingFromViewModel = false

        binding.btnSelectApps.text = getString(R.string.select_apps_count, filter.allowedApps.size)
        binding.btnStripApps.text = "${getString(R.string.nf_strip_apps)} (${filter.stripEntries.size})"
        binding.btnBlockedAllowThrough.isVisible = filter.filterBlockedApps
        val allowThroughApps = filter.blockedAllowThrough.count { !it.contains('|') }
        binding.btnBlockedAllowThrough.text =
            "${getString(R.string.nf_blocked_allow_through)} ($allowThroughApps)"
        renderReminders(filter)
        updateAccessCard()
    }

    private fun renderReminders(filter: NotificationFilterConfig) {
        val container = binding.remindersContainer
        container.removeAllViews()
        val dayNames = DateFormatSymbols.getInstance().shortWeekdays // index 1 = Sunday
        for (weekday in 0 until 7) {
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(requireContext()).apply {
                text = dayNames[weekday + 1]
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
                layoutParams = LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            val chips = ChipGroup(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            filter.remindersFor(weekday).sorted().forEach { minutes ->
                chips.addView(Chip(requireContext()).apply {
                    text = formatTime(minutes)
                    isCloseIconVisible = true
                    setOnCloseIconClickListener { viewModel.removeReminder(weekday, minutes) }
                })
            }
            if (filter.remindersFor(weekday).size < NotificationFilterConfig.MAX_REMINDERS_PER_DAY) {
                chips.addView(Chip(requireContext()).apply {
                    text = getString(R.string.nf_add_reminder)
                    setChipIconResource(R.drawable.ic_notifications_outline)
                    setOnClickListener { pickReminder(weekday) }
                })
            }
            row.addView(chips)
            container.addView(row)
        }
    }

    private fun pickReminder(weekday: Int) {
        val picker = MaterialTimePicker.Builder()
            .setTimeFormat(TimeFormat.CLOCK_12H)
            .setHour(20)
            .setMinute(0)
            .setTitleText(R.string.nf_pick_reminder_time)
            .build()
        picker.addOnPositiveButtonClickListener { viewModel.addReminder(weekday, picker.hour * 60 + picker.minute) }
        picker.show(childFragmentManager, "reminder_time_picker")
    }

    private fun formatTime(minutes: Int): String {
        val time = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, minutes / 60)
            set(Calendar.MINUTE, minutes % 60)
        }.time
        return java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(time)
    }

    private fun hasNotificationAccess(): Boolean =
        requireContext().packageName in NotificationManagerCompat.getEnabledListenerPackages(requireContext())

    private fun askForNotificationAccess() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.nf_access_title)
            .setMessage(R.string.nf_access_message)
            .setPositiveButton(R.string.proceed) { _, _ -> openNotificationAccessSettings() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun openNotificationAccessSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun updateAccessCard() {
        val binding = _binding ?: return
        binding.cardAccess.isVisible = binding.switchIsActive.isChecked && !hasNotificationAccess()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
