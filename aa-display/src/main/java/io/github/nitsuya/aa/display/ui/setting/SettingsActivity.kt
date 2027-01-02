package io.github.nitsuya.aa.display.ui.setting

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen
import androidx.preference.TwoStatePreference
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.duzhaokun123.template.bases.BaseActivity
import io.github.nitsuya.aa.display.BuildConfig
import io.github.nitsuya.aa.display.CoreApi
import io.github.nitsuya.aa.display.R
import io.github.nitsuya.aa.display.databinding.ActivitySettingsBinding
import io.github.nitsuya.aa.display.nav.NavCustomIconStore
import io.github.nitsuya.aa.display.nav.NavNotificationBus
import io.github.nitsuya.aa.display.nav.NavProfileStore
import io.github.nitsuya.aa.display.service.MediaNotificationListenerService
import io.github.nitsuya.aa.display.service.NavAccessibilityService
import io.github.nitsuya.aa.display.ui.main.MainActivity
import io.github.nitsuya.aa.display.util.AABroadcastConst
import io.github.nitsuya.aa.display.util.AADisplayConfig
import io.github.nitsuya.aa.display.util.AADisplayLogger
import io.github.nitsuya.aa.display.util.BuiltinLauncherPolicy
import io.github.nitsuya.aa.display.util.CarGpsOverrideMode
import io.github.nitsuya.aa.display.util.SysbarButtonOrder
import io.github.nitsuya.aa.display.util.VoiceAssistTarget
import io.github.nitsuya.aa.display.util.VoiceControlPolicy
import io.github.nitsuya.template.bases.runIO
import io.github.nitsuya.template.bases.runMain
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


class SettingsActivity : BaseActivity<ActivitySettingsBinding>(ActivitySettingsBinding::class.java) {
    override fun initViews() {
        supportFragmentManager
            .beginTransaction()
            .replace(R.id.fl_root, SettingsFragment())
            .commit()
    }

    class SettingsFragment : PreferenceFragmentCompat() {
        private val locationPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { }

        private val customAtlasPickerLauncher = registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri == null) return@registerForActivityResult
            val ctx = context ?: return@registerForActivityResult
            runIO {
                val ok = NavCustomIconStore.importAtlas(ctx, uri)
                runMain {
                    if (!isAdded) return@runMain
                    if (ok) {
                        preferenceManager.sharedPreferences?.edit()
                            ?.putBoolean(AADisplayConfig.CarNavCustomBitmapEnabled.key, true)
                            ?.apply()
                        updateCustomBitmapPreferences()
                        Toast.makeText(requireContext(), R.string.toast_car_nav_custom_bitmap_imported, Toast.LENGTH_SHORT).show()
                    } else {
                        updateCustomBitmapPreferences()
                        Toast.makeText(requireContext(), R.string.toast_car_nav_custom_bitmap_import_failed, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        private val exportNavDataLauncher = registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/json")
        ) { uri ->
            if (uri == null) return@registerForActivityResult
            val ctx = context ?: return@registerForActivityResult
            runIO {
                val ok = runCatching {
                    val json = NavProfileStore.buildExportBundleJson(ctx)
                    ctx.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("Failed to open output stream")
                }.isSuccess
                runMain {
                    if (!isAdded) return@runMain
                    val msgRes = if (ok) {
                        R.string.toast_car_nav_export_success
                    } else {
                        R.string.toast_car_nav_export_failed
                    }
                    Toast.makeText(requireContext(), msgRes, Toast.LENGTH_LONG).show()
                }
            }
        }

        private val importNavProfileLauncher = registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri == null) return@registerForActivityResult
            val ctx = context ?: return@registerForActivityResult
            runIO {
                val result = runCatching {
                    val rawJson = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                        stream.bufferedReader(Charsets.UTF_8).readText()
                    } ?: error("Failed to open input stream")
                    NavProfileStore.importProfilesFromJson(ctx, rawJson)
                }.getOrElse { e ->
                    io.github.nitsuya.aa.display.nav.NavImportResult(
                        importedProfiles = emptyList(),
                        errorMessage = e.message ?: e.javaClass.simpleName,
                    )
                }
                runMain {
                    if (!isAdded) return@runMain
                    val importedCount = result.importedProfiles.size
                    val message = when {
                        importedCount > 0 && result.skippedExcludedCount > 0 -> getString(
                            R.string.toast_car_nav_import_success_with_skipped,
                            importedCount,
                            result.skippedExcludedCount,
                        )
                        importedCount > 0 -> getString(
                            R.string.toast_car_nav_import_success,
                            importedCount,
                        )
                        result.skippedExcludedCount > 0 -> getString(
                            R.string.toast_car_nav_import_excluded_only,
                            result.skippedExcludedCount,
                        )
                        else -> getString(
                            R.string.toast_car_nav_import_failed,
                            result.errorMessage ?: "Invalid JSON",
                        )
                    }
                    Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
                }
            }
        }

        private fun ensureLocationPermissionIfNeeded() {
            val ctx = requireContext()
            val fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (!fine && !coarse) {
                locationPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    )
                )
            }
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            requireContext().theme.applyStyle(rikka.material.preference.R.style.ThemeOverlay_Rikka_Material3_Preference, true)
            preferenceManager.apply {
                sharedPreferencesName = AADisplayConfig.ConfigName
                sharedPreferencesMode = Context.MODE_PRIVATE
            }
            setPreferencesFromResource(R.xml.pref_aadisplay_config, rootKey)

            findPreference<Preference>("AppVersion")?.summary =
                MainActivity.formatDisplayVersion(BuildConfig.VERSION_NAME)

            // App picker preferences
            setupAppPickerPreference(AADisplayConfig.LauncherPackage.key, "com.autonavi.amapauto")
            setupAppPickerPreference(
                key = AADisplayConfig.HomePackage.key,
                defaultValue = "com.ss.squarehome2",
                allowBuiltinLauncher = true,
                onChanged = { updateBuiltinLauncherAppsPreference() },
            )
            setupBuiltinLauncherAppsPreference()

            // Debug log toggle: sync with AADisplayLogger
            findPreference<Preference>("DebugInputInjectionLog")?.setOnPreferenceChangeListener { _, newValue ->
                AADisplayLogger.enabled = newValue as Boolean
                if (newValue) AADisplayLogger.clear()
                true
            }

            findPreference<Preference>(AADisplayConfig.DisplayImePolicy.key)?.setOnPreferenceChangeListener { _, newValue ->
                (newValue as? String)?.toIntOrNull()?.let { policy ->
                    runIO { CoreApi.setDisplayImePolicy(policy) }
                }
                true
            }

            findPreference<Preference>(AADisplayConfig.ShowFloatingController.key)?.setOnPreferenceChangeListener { _, newValue ->
                runIO { CoreApi.setShowFloatingController(newValue == true) }
                true
            }

            // Export log button
            findPreference<Preference>("ExportDiagnosticLog")?.setOnPreferenceClickListener {
                if (!AADisplayLogger.enabled) {
                    Toast.makeText(requireContext(), R.string.toast_enable_debug_log_first, Toast.LENGTH_LONG).show()
                    return@setOnPreferenceClickListener true
                }
                val path = AADisplayLogger.exportToFile(requireContext())
                if (path != null) {
                    Toast.makeText(requireContext(), getString(R.string.toast_log_exported, path), Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(requireContext(), R.string.toast_export_failed, Toast.LENGTH_SHORT).show()
                }
                true
            }

            findPreference<Preference>(AADisplayConfig.MediaBarEnabled.key)?.setOnPreferenceChangeListener { _, newValue ->
                if (newValue == true && !MediaNotificationListenerService.isEnabled(requireContext())) {
                    Toast.makeText(requireContext(), R.string.toast_media_bar_need_notification_access, Toast.LENGTH_LONG).show()
                }
                true
            }

            findPreference<Preference>(AADisplayConfig.PseudoSplitScreenEnabled.key)?.setOnPreferenceChangeListener { _, newValue ->
                val active = (newValue == true)
                val order = SysbarButtonOrder.fromConfig(AADisplayConfig.SysbarButtonOrder.get(preferenceManager.sharedPreferences)).configValue
                runCatching {
                    requireContext().sendBroadcast(Intent(AABroadcastConst.ACTION_SYNC_SPLIT_UI).apply {
                        putExtra(AABroadcastConst.EXTRA_SPLIT_FEATURE_ACTIVE, active)
                        putExtra(AABroadcastConst.EXTRA_SYSBAR_ORDER, order)
                    })
                }
                true
            }

            findPreference<Preference>(AADisplayConfig.SysbarButtonOrder.key)?.setOnPreferenceChangeListener { _, newValue ->
                val active = AADisplayConfig.PseudoSplitScreenEnabled.get(preferenceManager.sharedPreferences)
                val order = SysbarButtonOrder.fromConfig(newValue as? String).configValue
                runCatching {
                    requireContext().sendBroadcast(Intent(AABroadcastConst.ACTION_SYNC_SPLIT_UI).apply {
                        putExtra(AABroadcastConst.EXTRA_SPLIT_FEATURE_ACTIVE, active)
                        putExtra(AABroadcastConst.EXTRA_SYSBAR_ORDER, order)
                    })
                }
                true
            }

            findPreference<Preference>(AADisplayConfig.CarGpsOverrideEnabled.key)?.setOnPreferenceChangeListener { _, newValue ->
                if (newValue == true) {
                    ensureLocationPermissionIfNeeded()
                    val mode = CarGpsOverrideMode.fromConfig(
                        AADisplayConfig.CarGpsOverrideMode.get(preferenceManager.sharedPreferences)
                    )
                    val hintRes = if (mode == CarGpsOverrideMode.MOCK) {
                        R.string.toast_car_gps_mock_location_hint
                    } else {
                        R.string.toast_car_gps_system_inject_hint
                    }
                    Toast.makeText(requireContext(), hintRes, Toast.LENGTH_LONG).show()
                }
                true
            }

            findPreference<Preference>(AADisplayConfig.CarGpsOverrideMode.key)?.setOnPreferenceChangeListener { _, newValue ->
                if (newValue == CarGpsOverrideMode.MOCK.configValue) {
                    Toast.makeText(requireContext(), R.string.toast_car_gps_mock_location_hint, Toast.LENGTH_LONG).show()
                }
                true
            }

            findPreference<Preference>(AADisplayConfig.SysbarGpsIndicatorEnabled.key)?.setOnPreferenceChangeListener { _, newValue ->
                val enabled = (newValue == true)
                runCatching {
                    requireContext().sendBroadcast(Intent(AABroadcastConst.ACTION_SYNC_SPLIT_UI).apply {
                        putExtra(AABroadcastConst.EXTRA_GPS_INDICATOR_ENABLED, enabled)
                    })
                }
                true
            }

            findPreference<Preference>(AADisplayConfig.GpsDebugBarEnabled.key)?.setOnPreferenceChangeListener { _, newValue ->
                if (newValue == true) {
                    ensureLocationPermissionIfNeeded()
                }
                true
            }

            findPreference<Preference>("MediaBarNotificationAccess")?.setOnPreferenceClickListener {
                runCatching {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
                true
            }

            val warnNavAccess: (Any?) -> Boolean = { newValue ->
                if (newValue == true && !NavAccessibilityService.isEnabled(requireContext())) {
                    Toast.makeText(requireContext(), R.string.toast_car_nav_need_accessibility, Toast.LENGTH_LONG).show()
                }
                true
            }
            findPreference<Preference>(AADisplayConfig.CarNavClusterEnabled.key)?.setOnPreferenceChangeListener { _, v ->
                warnNavAccess(v)
            }
            findPreference<Preference>(AADisplayConfig.CarNavCaptureEnabled.key)?.setOnPreferenceChangeListener { _, v ->
                NavNotificationBus.captureEnabled = (v == true)
                warnNavAccess(v)
            }
            findPreference<Preference>("CarNavProfileManager")?.setOnPreferenceClickListener {
                NavProfileManagerDialog.show(requireContext())
                true
            }
            findPreference<Preference>("CarNavExportData")?.setOnPreferenceClickListener {
                val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                exportNavDataLauncher.launch("aadisplay_nav_feedback_$ts.json")
                true
            }
            findPreference<Preference>("CarNavImportProfile")?.setOnPreferenceClickListener {
                importNavProfileLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                true
            }
            findPreference<Preference>("CarNavAccessibilityAccess")?.setOnPreferenceClickListener {
                runCatching {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                true
            }
            findPreference<Preference>(AADisplayConfig.CarNavCustomBitmapEnabled.key)?.setOnPreferenceChangeListener { _, newValue ->
                if (newValue == true && !NavCustomIconStore.hasCustomAtlas(requireContext())) {
                    Toast.makeText(requireContext(), R.string.toast_car_nav_custom_bitmap_need_image, Toast.LENGTH_LONG).show()
                    false
                } else {
                    true
                }
            }
            findPreference<Preference>("CarNavCustomBitmapImage")?.setOnPreferenceClickListener {
                val ctx = requireContext()
                if (!NavCustomIconStore.hasCustomAtlas(ctx)) {
                    customAtlasPickerLauncher.launch(arrayOf("image/*"))
                } else {
                    val actions = arrayOf(
                        getString(R.string.car_nav_custom_bitmap_action_change),
                        getString(R.string.car_nav_custom_bitmap_action_clear),
                    )
                    MaterialAlertDialogBuilder(ctx)
                        .setTitle(R.string.pref_car_nav_custom_bitmap_image_title)
                        .setItems(actions) { _, which ->
                            when (which) {
                                0 -> customAtlasPickerLauncher.launch(arrayOf("image/*"))
                                1 -> {
                                    NavCustomIconStore.clearAtlas(ctx)
                                    preferenceManager.sharedPreferences?.edit()
                                        ?.putBoolean(AADisplayConfig.CarNavCustomBitmapEnabled.key, false)
                                        ?.apply()
                                    updateCustomBitmapPreferences()
                                    Toast.makeText(ctx, R.string.toast_car_nav_custom_bitmap_cleared, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                true
            }
            findPreference<Preference>(AADisplayConfig.AutoBlackoutOnConnect.key)?.setOnPreferenceChangeListener { _, newValue ->
                updateVoiceAndBlackoutPreferences(autoBlackoutOverride = (newValue == true))
                true
            }
            findPreference<Preference>(AADisplayConfig.VoiceAssistTarget.key)?.setOnPreferenceChangeListener { _, newValue ->
                updateVoiceAndBlackoutPreferences(voiceTargetOverride = newValue as? String)
                true
            }
            findPreference<Preference>(AADisplayConfig.BlackoutDoubleTapVoiceEnabled.key)?.setOnPreferenceChangeListener { _, newValue ->
                updateVoiceAndBlackoutPreferences(doubleTapOverride = (newValue == true))
                true
            }
            findPreference<Preference>(AADisplayConfig.PhoneNavSubDisplayEnabled.key)?.setOnPreferenceChangeListener { _, newValue ->
                updatePhoneNavSubDisplayPreferences(enabledOverride = (newValue == true))
                true
            }
            findPreference<Preference>(AADisplayConfig.PhoneNavSubDisplayMaskBg.key)?.setOnPreferenceChangeListener { _, newValue ->
                if (newValue == true && !NavAccessibilityService.isEnabled(requireContext())) {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.dialog_phone_nav_mask_bg_need_accessibility_title)
                        .setMessage(R.string.dialog_phone_nav_mask_bg_need_accessibility_message)
                        .setPositiveButton(R.string.dialog_open_accessibility_settings) { _, _ ->
                            runCatching {
                                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                true
            }
            findPreference<Preference>(AADisplayConfig.PhoneDisplayNightMode.key)?.setOnPreferenceChangeListener { _, _ ->
                view?.post { activity?.recreate() }
                true
            }
            updateNotificationAccessSummary()
            updateAccessibilityAccessSummary()
            updateCustomBitmapPreferences()
            updateVoiceAndBlackoutPreferences()
            updatePhoneNavSubDisplayPreferences()
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            setDivider(null)
            listView?.apply {
                clipToPadding = false
                val bottomPad = (24 * resources.displayMetrics.density).toInt()
                setPadding(paddingLeft, paddingTop, paddingRight, bottomPad)
                addItemDecoration(SettingsSectionItemDecoration(requireContext()) { preferenceScreen })
            }
        }

        override fun onResume() {
            super.onResume()
            updateNotificationAccessSummary()
            updateAccessibilityAccessSummary()
            updateCustomBitmapPreferences()
            updateVoiceAndBlackoutPreferences()
            updatePhoneNavSubDisplayPreferences()
            updateBuiltinLauncherAppsPreference()
        }

        private fun updatePhoneNavSubDisplayPreferences(enabledOverride: Boolean? = null) {
            val prefs = preferenceManager.sharedPreferences
            val enabled = enabledOverride ?: AADisplayConfig.PhoneNavSubDisplayEnabled.get(prefs)
            findPreference<Preference>(AADisplayConfig.PhoneNavSubDisplayFitMode.key)?.isEnabled = enabled
            findPreference<Preference>(AADisplayConfig.PhoneNavSubDisplayMaskBg.key)?.isEnabled = enabled
        }

        private fun updateVoiceAndBlackoutPreferences(
            autoBlackoutOverride: Boolean? = null,
            voiceTargetOverride: String? = null,
            doubleTapOverride: Boolean? = null,
        ) {
            val prefs = preferenceManager.sharedPreferences
            val autoBlackout = autoBlackoutOverride ?: AADisplayConfig.AutoBlackoutOnConnect.get(prefs)
            val doubleTap = doubleTapOverride ?: AADisplayConfig.BlackoutDoubleTapVoiceEnabled.get(prefs)
            val resolvedTarget = VoiceControlPolicy.resolveVoiceAssistTarget(
                targetConfig = voiceTargetOverride ?: AADisplayConfig.VoiceAssistTarget.get(prefs),
                legacyShell = AADisplayConfig.VoiceAssistShell.get(prefs),
            )
            findPreference<Preference>(AADisplayConfig.AutoBlackoutDelaySec.key)?.isEnabled = autoBlackout
            findPreference<Preference>(AADisplayConfig.ScreenOffBlackOverlayFallback.key)?.isEnabled = !doubleTap
            findPreference<Preference>(AADisplayConfig.VoiceAssistInAppFailureAction.key)?.isEnabled =
                (resolvedTarget == VoiceAssistTarget.IN_APP)
            findPreference<Preference>(AADisplayConfig.VoiceAssistCancelAction.key)?.isEnabled =
                (resolvedTarget == VoiceAssistTarget.IN_APP)
            findPreference<Preference>(AADisplayConfig.VoiceAssistSinglePressCancelEnabled.key)?.isEnabled =
                (resolvedTarget == VoiceAssistTarget.IN_APP)
            findPreference<Preference>(AADisplayConfig.VoiceAssistShell.key)?.isEnabled =
                (resolvedTarget == VoiceAssistTarget.SHELL)
            findPreference<androidx.preference.ListPreference>(AADisplayConfig.VoiceAssistTarget.key)?.let { listPref ->
                if (voiceTargetOverride == null && listPref.value != resolvedTarget.configValue) {
                    listPref.value = resolvedTarget.configValue
                }
            }
        }

        private fun updateNotificationAccessSummary() {
            val pref = findPreference<Preference>("MediaBarNotificationAccess") ?: return
            val granted = MediaNotificationListenerService.isEnabled(requireContext())
            pref.setSummary(
                if (granted) R.string.pref_media_bar_notification_access_granted
                else R.string.pref_media_bar_notification_access_denied
            )
        }

        private fun updateAccessibilityAccessSummary() {
            val pref = findPreference<Preference>("CarNavAccessibilityAccess") ?: return
            val granted = NavAccessibilityService.isEnabled(requireContext())
            pref.setSummary(
                if (granted) R.string.pref_car_nav_accessibility_access_granted
                else R.string.pref_car_nav_accessibility_access_denied
            )
        }

        private fun updateCustomBitmapPreferences() {
            val ctx = context ?: return
            val hasAtlas = NavCustomIconStore.hasCustomAtlas(ctx)
            val prefs = preferenceManager.sharedPreferences
            if (!hasAtlas && prefs?.getBoolean(AADisplayConfig.CarNavCustomBitmapEnabled.key, false) == true) {
                prefs.edit().putBoolean(AADisplayConfig.CarNavCustomBitmapEnabled.key, false).apply()
            }
            findPreference<TwoStatePreference>(AADisplayConfig.CarNavCustomBitmapEnabled.key)?.apply {
                isEnabled = hasAtlas
                isChecked = hasAtlas && (prefs?.getBoolean(AADisplayConfig.CarNavCustomBitmapEnabled.key, false) == true)
                setSummary(
                    if (hasAtlas) R.string.pref_car_nav_custom_bitmap_enabled_summary_ready
                    else R.string.pref_car_nav_custom_bitmap_enabled_summary_unregistered
                )
            }
            findPreference<Preference>("CarNavCustomBitmapImage")?.setSummary(
                if (hasAtlas) R.string.pref_car_nav_custom_bitmap_image_summary_registered
                else R.string.pref_car_nav_custom_bitmap_image_summary_empty
            )
        }

        private fun setupAppPickerPreference(
            key: String,
            defaultValue: String,
            allowBuiltinLauncher: Boolean = false,
            onChanged: (() -> Unit)? = null,
        ) {
            val pref = findPreference<Preference>(key) ?: return
            val prefs = preferenceManager.sharedPreferences
            fun applyDisplay(pkg: String?) {
                val display = AppPickerDialog.resolvePackageDisplay(requireContext(), pkg)
                pref.icon = display.icon
                pref.summary = AppPickerDialog.formatPackageSummary(requireContext(), display)
            }
            val current = prefs?.getString(key, defaultValue)
            applyDisplay(current)

            pref.setOnPreferenceClickListener {
                val latest = prefs?.getString(key, defaultValue)
                AppPickerDialog.show(
                    context = requireContext(),
                    title = pref.title ?: key,
                    currentPackage = latest,
                    allowEmpty = true,
                    allowBuiltinLauncher = allowBuiltinLauncher,
                ) { selectedPackage ->
                    prefs?.edit()?.putString(key, selectedPackage)?.apply()
                    if (key == AADisplayConfig.LauncherPackage.key || key == AADisplayConfig.HomePackage.key) {
                        runIO {
                            CoreApi.syncLauncherConfig(
                                AADisplayConfig.LauncherPackage.get(prefs),
                                AADisplayConfig.HomePackage.get(prefs),
                            )
                        }
                    }
                    applyDisplay(selectedPackage)
                    onChanged?.invoke()
                }
                true
            }
        }

        private fun setupBuiltinLauncherAppsPreference() {
            val pref = findPreference<Preference>(AADisplayConfig.BuiltinLauncherApps.key) ?: return
            val prefs = preferenceManager.sharedPreferences
            updateBuiltinLauncherAppsPreference()
            pref.setOnPreferenceClickListener {
                val currentList = AADisplayConfig.BuiltinLauncherApps.get(prefs).toList()
                AppPickerDialog.showMultiSelect(
                    context = requireContext(),
                    title = pref.title ?: AADisplayConfig.BuiltinLauncherApps.key,
                    selectedPackages = currentList,
                ) { selected ->
                    prefs?.edit()
                        ?.putString(
                            AADisplayConfig.BuiltinLauncherApps.key,
                            BuiltinLauncherPolicy.serializePackageList(selected),
                        )
                        ?.apply()
                    updateBuiltinLauncherAppsPreference()
                }
                true
            }
        }

        private fun updateBuiltinLauncherAppsPreference() {
            val ctx = context ?: return
            val pref = findPreference<Preference>(AADisplayConfig.BuiltinLauncherApps.key) ?: return
            val prefs = preferenceManager.sharedPreferences
            val homePkg = AADisplayConfig.HomePackage.get(prefs)
            pref.isVisible = BuiltinLauncherPolicy.isBuiltinLauncher(homePkg)
            val selected = AADisplayConfig.BuiltinLauncherApps.get(prefs).toList()
            if (selected.isEmpty()) {
                pref.setSummary(R.string.pref_builtin_launcher_apps_summary_empty)
            } else {
                val labels = selected.take(3).map { pkg ->
                    AppPickerDialog.resolvePackageDisplay(ctx, pkg).label ?: pkg
                }
                val preview = labels.joinToString(", ") + if (selected.size > 3) "..." else ""
                pref.summary = getString(R.string.pref_builtin_launcher_apps_summary_count, selected.size, preview)
            }
        }
    }

    private class SettingsSectionItemDecoration(
        context: Context,
        private val screenProvider: () -> PreferenceScreen?,
    ) : RecyclerView.ItemDecoration() {

        private sealed interface RowKind {
            data object Category : RowKind
            data class Item(val isLastInCategory: Boolean) : RowKind
        }

        private val density = context.resources.displayMetrics.density
        private val horizontalMargin = (12 * density).toInt()
        private val innerPadding = (16 * density).toInt()
        private val cornerRadius = 14f * density
        private val dividerHeight = maxOf(1, (1 * density).toInt())

        private val bodyColor = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurfaceContainer,
            Color.TRANSPARENT,
        )
        private val dividerPaint = Paint().apply {
            color = MaterialColors.getColor(
                context,
                com.google.android.material.R.attr.colorOutlineVariant,
                0x20808080,
            )
        }
        private val middleBg = GradientDrawable().apply { setColor(bodyColor) }
        private val bottomBg = GradientDrawable().apply {
            setColor(bodyColor)
            cornerRadii = floatArrayOf(
                0f, 0f,
                0f, 0f,
                cornerRadius, cornerRadius,
                cornerRadius, cornerRadius,
            )
        }

        private fun buildRows(): List<RowKind> {
            val screen = screenProvider() ?: return emptyList()
            val rows = ArrayList<RowKind>(64)
            for (i in 0 until screen.preferenceCount) {
                val entry = screen.getPreference(i)
                if (!entry.isVisible) continue
                if (entry is PreferenceCategory) {
                    rows += RowKind.Category
                    val visibleChildren = (0 until entry.preferenceCount)
                        .map { entry.getPreference(it) }
                        .filter { it.isVisible }
                    val lastIdx = visibleChildren.lastIndex
                    for (idx in visibleChildren.indices) {
                        rows += RowKind.Item(isLastInCategory = idx == lastIdx)
                    }
                } else {
                    rows += RowKind.Item(isLastInCategory = true)
                }
            }
            return rows
        }

        override fun getItemOffsets(
            outRect: Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State,
        ) {
            val pos = parent.getChildAdapterPosition(view)
            if (pos == RecyclerView.NO_POSITION) return
            val rows = buildRows()
            val row = rows.getOrNull(pos) ?: return
            if (row is RowKind.Item) {
                outRect.left = horizontalMargin
                outRect.right = horizontalMargin
            }
        }

        override fun onDraw(
            canvas: Canvas,
            parent: RecyclerView,
            state: RecyclerView.State,
        ) {
            val rows = buildRows()
            if (rows.isEmpty()) return
            val left = horizontalMargin
            val right = parent.width - horizontalMargin
            if (right <= left) return

            for (i in 0 until parent.childCount) {
                val child = parent.getChildAt(i)
                val pos = parent.getChildAdapterPosition(child)
                if (pos == RecyclerView.NO_POSITION) continue
                val row = rows.getOrNull(pos) as? RowKind.Item ?: continue

                val top = child.top
                val bottom = child.bottom
                val bg = if (row.isLastInCategory) bottomBg else middleBg
                bg.setBounds(left, top, right, bottom)
                bg.draw(canvas)

                if (!row.isLastInCategory) {
                    canvas.drawRect(
                        (left + innerPadding).toFloat(),
                        (bottom - dividerHeight).toFloat(),
                        (right - innerPadding).toFloat(),
                        bottom.toFloat(),
                        dividerPaint,
                    )
                }
            }
        }
    }
}
