package io.github.nitsuya.aa.display.ui.setting

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import io.github.duzhaokun123.template.bases.BaseActivity
import io.github.nitsuya.aa.display.R
import io.github.nitsuya.aa.display.databinding.ActivitySettingsBinding
import io.github.nitsuya.aa.display.service.MediaNotificationListenerService
import io.github.nitsuya.aa.display.util.AADisplayConfig
import io.github.nitsuya.aa.display.util.AADisplayLogger
import io.github.nitsuya.aa.display.util.CarGpsOverrideMode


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

            // App picker preferences
            setupAppPickerPreference(AADisplayConfig.LauncherPackage.key, "com.autonavi.amapauto")
            setupAppPickerPreference(AADisplayConfig.HomePackage.key, "com.ss.squarehome2")

            // Debug log toggle: sync with AADisplayLogger
            findPreference<Preference>("DebugInputInjectionLog")?.setOnPreferenceChangeListener { _, newValue ->
                AADisplayLogger.enabled = newValue as Boolean
                if (newValue) AADisplayLogger.clear()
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
            updateNotificationAccessSummary()
        }

        override fun onResume() {
            super.onResume()
            updateNotificationAccessSummary()
        }

        private fun updateNotificationAccessSummary() {
            val pref = findPreference<Preference>("MediaBarNotificationAccess") ?: return
            val granted = MediaNotificationListenerService.isEnabled(requireContext())
            pref.setSummary(
                if (granted) R.string.pref_media_bar_notification_access_granted
                else R.string.pref_media_bar_notification_access_denied
            )
        }

        private fun setupAppPickerPreference(key: String, defaultValue: String) {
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
                    allowEmpty = true
                ) { selectedPackage ->
                    prefs?.edit()?.putString(key, selectedPackage)?.apply()
                    applyDisplay(selectedPackage)
                }
                true
            }
        }
    }



}
