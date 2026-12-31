package com.andrerinas.openheadunit.main

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.main.settings.SettingItem
import com.andrerinas.openheadunit.main.settings.SettingsAdapter
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.BluetoothHelper
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.SettingsProfile
import com.andrerinas.openheadunit.utils.SettingsProfilePolicy
import com.andrerinas.openheadunit.utils.SettingsProfileSwitcher
import com.andrerinas.openheadunit.utils.SettingsProfiles
import com.andrerinas.openheadunit.utils.SettingsRestoreHandler
import com.andrerinas.openheadunit.utils.ToastUtils
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** The list of settings profiles: pick one, edit the list, and choose the trigger devices. */
class SettingsProfilesFragment : Fragment() {
    private lateinit var settings: Settings
    private lateinit var recyclerView: RecyclerView
    private val settingsAdapter = SettingsAdapter()
    private var pickerFor: String? = null

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pickerFor?.let(::showTriggerPicker)
        else ToastUtils.showToast(requireContext(), R.string.bt_permission_denied, Toast.LENGTH_LONG, force = true)
    }

    private val enableLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) pickerFor?.let(::showTriggerPicker)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_vehicle_info, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        settings = App.provide(requireContext()).settings
        pickerFor = savedInstanceState?.getString(KEY_PICKER_FOR)
        view.findViewById<MaterialToolbar>(R.id.toolbar).apply {
            setTitle(R.string.settings_profiles)
            setNavigationOnClickListener { findNavController().navigateUp() }
        }
        recyclerView = view.findViewById(R.id.recycler_view)
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = settingsAdapter
        updateList()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PICKER_FOR, pickerFor)
    }

    private fun state() = settings.profileStore?.read() ?: SettingsProfiles()

    private fun updateList() {
        val state = state()
        val items = mutableListOf<SettingItem>()
        items.add(SettingItem.SettingEntry(
            stableId = "profileInUse",
            nameResId = R.string.settings_profile_in_use,
            value = selectionLabel(state),
            onClick = { showPickDialog() }
        ))
        items.add(SettingItem.InfoBanner("profilePriority", R.string.settings_profile_priority))
        if (showsModuleNotice()) {
            items.add(SettingItem.InfoBanner("profileModule", R.string.settings_profile_module_notice))
        }
        items.add(SettingItem.CategoryHeader("profiles", R.string.settings_profile_list))
        state.profiles.forEach { profile ->
            items.add(SettingItem.SettingEntry(
                stableId = "profile-${profile.id}",
                nameResId = R.string.settings_profile_name,
                nameOverride = profile.name,
                value = listOfNotNull(
                    getString(R.string.settings_profile_active).takeIf { profile.id == state.active },
                    BluetoothDevicePicker.summaryFor(requireContext(), profile.triggers)
                ).joinToString(", "),
                onClick = { showProfileDialog(profile.id) }
            ))
        }
        items.add(SettingItem.ActionButton("profileAdd", R.string.settings_profile_add) { showAddDialog() })
        settingsAdapter.submitList(items)
    }

    private fun showsModuleNotice() = SettingsProfilePolicy.showsModuleNotice(
        BluetoothHelper.externalBtEvidence, BluetoothHelper.fytModuleEvidence
    )

    private fun selectionLabel(state: SettingsProfiles): String {
        val name = state.profiles.firstOrNull { it.id == state.active }?.name
            ?: getString(R.string.settings_profile_base)
        return if (state.selection == null) "${getString(R.string.settings_profile_automatic)}: $name" else name
    }

    private fun showPickDialog() {
        val state = state()
        val selections = listOf(null, SettingsProfilePolicy.BASE) + state.profiles.map { it.id }
        val labels = listOf(getString(R.string.settings_profile_automatic), getString(R.string.settings_profile_base)) +
            state.profiles.map { it.name }
        dialog()
            .setTitle(R.string.settings_profile_in_use)
            .setSingleChoiceItems(labels.toTypedArray(), selections.indexOf(state.selection)) { dialog, which ->
                dialog.dismiss()
                pick(selections[which])
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun pick(selection: String?) {
        val switcher = AapService.instance?.profileSwitcher
        val before = SettingsRestoreHandler.capture(requireContext(), settings)
        if (switcher == null) {
            SettingsProfileSwitcher.pickWithoutService(
                requireContext(), settings, selection, SettingsProfilePolicy.Cause.PICK
            )
        } else if (switcher.pick(selection, SettingsProfilePolicy.Cause.PICK) == SettingsProfileSwitcher.Result.PENDING) {
            ToastUtils.showToast(requireContext(), R.string.settings_profile_waits, Toast.LENGTH_LONG, force = true)
        }
        updateList()
        rebuildIfChanged(switcher, before)
    }

    /** Scale, orientation and mirroring are read only when the screen is built. */
    private fun rebuildIfChanged(switcher: SettingsProfileSwitcher?, before: SettingsRestoreHandler.Snapshot) {
        val changed = switcher?.screenChanged ?: SettingsRestoreHandler.requiresRecreation(before, settings)
        if (changed) requireActivity().recreate()
    }

    private fun showProfileDialog(id: String) {
        val profile = state().profiles.firstOrNull { it.id == id } ?: return
        val actions = listOf<Pair<Int, () -> Unit>>(
            R.string.settings_profile_triggers to { showTriggerPicker(id) },
            R.string.settings_profile_rename to { showRenameDialog(profile) },
            R.string.move_up to { move(profile, -1) },
            R.string.move_down to { move(profile, 1) },
            R.string.delete to { confirmDelete(profile) },
        )
        dialog()
            .setTitle(profile.name)
            .setItems(actions.map { getString(it.first) }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showAddDialog() = askName(R.string.settings_profile_add, "") { name ->
        settings.addProfiles(listOf(SettingsProfile("", name)))
        changed("created ${state().profiles.lastOrNull()?.name}")
    }

    private fun showRenameDialog(profile: SettingsProfile) =
        askName(R.string.settings_profile_rename, profile.name) { name ->
            settings.profileStore?.update { it.rename(profile.id, name) }
            changed("renamed ${profile.name} to $name")
        }

    private fun move(profile: SettingsProfile, by: Int) {
        val to = state().profiles.indexOfFirst { it.id == profile.id } + by
        settings.profileStore?.update { it.move(profile.id, to) }
        AapService.instance?.profileSwitcher?.listChanged()
        changed("moved ${profile.name}")
    }

    private fun confirmDelete(profile: SettingsProfile) {
        dialog()
            .setMessage(getString(R.string.settings_profile_delete_confirm, profile.name))
            .setPositiveButton(R.string.delete) { _, _ ->
                val switcher = AapService.instance?.profileSwitcher
                val before = SettingsRestoreHandler.capture(requireContext(), settings)
                val deleted = if (switcher != null) {
                    switcher.delete(profile.id)
                } else {
                    settings.profileStore?.update { it.delete(profile.id) }
                    SettingsProfileSwitcher.pickWithoutService(
                        requireContext(), settings, state().selection, SettingsProfilePolicy.Cause.PICK
                    )
                    true
                }
                if (!deleted) {
                    ToastUtils.showToast(requireContext(), R.string.settings_profile_delete_in_use, Toast.LENGTH_LONG, force = true)
                }
                changed(if (deleted) "deleted ${profile.name}" else "kept ${profile.name}, the connection still uses it")
                rebuildIfChanged(switcher, before)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showTriggerPicker(id: String) {
        pickerFor = id
        val context = requireContext()
        if (!BluetoothHelper.canReadPairedDevices(context)) {
            AppLog.i("SettingsProfile: cannot read paired devices")
            permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            return
        }
        val adapter = BluetoothHelper.getBluetoothAdapter(context)
        val module = showsModuleNotice()
        if (!module && (adapter == null || !adapter.isEnabled)) {
            if (adapter == null && BluetoothDevicePicker.showManufacturerDevices(context)) return
            enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return
        }
        val profile = state().profiles.firstOrNull { it.id == id } ?: return
        BluetoothDevicePicker.show(
            context, R.string.settings_profile_triggers, profile.triggers,
            noticeResId = R.string.settings_profile_module_notice.takeIf { module }
        ) { chosen ->
            settings.profileStore?.update { state -> state.change(id) { it.copy(triggers = chosen) } }
            AapService.instance?.profileSwitcher?.listChanged()
            changed("${chosen.size} trigger devices for ${profile.name}")
        }
    }

    private fun askName(@StringRes title: Int, current: String, use: (String) -> Unit) {
        val input = EditText(requireContext()).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setText(current)
            setHint(R.string.settings_profile_name)
        }
        dialog()
            .setTitle(title)
            .setView(input)
            .setPositiveButton(R.string.save) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) use(name)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun dialog() = MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)

    private fun changed(what: String) {
        AppLog.i("SettingsProfile: $what")
        if (view != null) updateList()
    }

    private companion object {
        const val KEY_PICKER_FOR = "trigger_picker_for"
    }
}
