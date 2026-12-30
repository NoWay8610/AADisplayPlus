package io.github.nitsuya.aa.display.ui.main

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.*
import android.widget.Toast
import androidx.core.net.toUri
import androidx.core.view.MenuProvider
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.topjohnwu.superuser.Shell
import io.github.duzhaokun123.template.bases.BaseActivity
import io.github.nitsuya.aa.display.BuildConfig
import io.github.nitsuya.aa.display.CoreApi
import io.github.nitsuya.aa.display.R
import io.github.nitsuya.aa.display.databinding.ActivityMainBinding
import io.github.nitsuya.aa.display.ui.setting.SettingsActivity
import io.github.nitsuya.aa.display.util.AADisplayConfig
import io.github.nitsuya.template.bases.getAttr


class MainActivity: BaseActivity<ActivityMainBinding>(ActivityMainBinding::class.java, Config.NO_BACK, Config.LAYOUT_MATCH_HORI), MenuProvider {
    companion object {
        const val TAG = "AADisplay_MainActivity"

        fun formatDisplayVersion(versionName: String?): String {
            val base = versionName.orEmpty()
            if (base.isEmpty()) return ""
            return if (BuildConfig.DEBUG && !base.endsWith("-debug")) "$base-debug" else base
        }
    }

    private var initXposed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityMainBinding.inflate(LayoutInflater.from(this))
        super.onCreate(savedInstanceState)
        addMenuProvider(this, this)
    }

    override fun initViews() {
        super.initViews()
        rootBinding.rootTb.apply {
            setLogo(R.drawable.ic_toolbar_app_icon)
            titleMarginStart = (10 * resources.displayMetrics.density).toInt()
        }
    }

    @SuppressLint("SetTextI18n")
    override fun initData() {
        val buildTime = CoreApi.buildTime
        Log.d(TAG, "buildtime: $buildTime ${BuildConfig.BUILD_TIME}")
        when(buildTime) {
            0L -> {
                baseBinding.ivIcon.setImageResource(R.drawable.ic_error_outline_24)
                baseBinding.tvActive.setText(R.string.not_activated)
                baseBinding.tvVersion.text = ""
                val colorError = android.R.attr.colorError
                val colorOnError = theme.getAttr(com.google.android.material.R.attr.colorOnError).data
                baseBinding.mcvStatus.setCardBackgroundColor(colorError)
                baseBinding.mcvStatus.outlineAmbientShadowColor = colorError
                baseBinding.mcvStatus.outlineSpotShadowColor = colorError
                baseBinding.tvActive.setTextColor(colorOnError)
                baseBinding.tvVersion.setTextColor(colorOnError)
                baseBinding.mcvInfo.visibility = View.GONE
            }
            BuildConfig.BUILD_TIME -> {
                initXposed = true
                baseBinding.ivIcon.setImageResource(R.drawable.ic_round_check_circle_24)
                baseBinding.tvActive.setText(R.string.activated)
                baseBinding.tvVersion.text = formatDisplayVersion(CoreApi.versionName)
            }
            else -> {
                initXposed = true
                baseBinding.ivIcon.setImageResource(R.drawable.ic_warning_amber_24)
                baseBinding.tvActive.setText(R.string.need_reboot)
                baseBinding.tvVersion.text = getString(R.string.version_mismatch_format, CoreApi.versionName, formatDisplayVersion(BuildConfig.VERSION_NAME))
                baseBinding.mcvStatus.setCardBackgroundColor(MaterialColors.harmonizeWithPrimary(this, getColor(R.color.color_warning)))
                baseBinding.mcvStatus.setOnClickListener {
                    MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.need_reboot)
                        .setPositiveButton(R.string.reboot) { _, _->
                            Shell.getShell().newJob().add("reboot").exec()
                        }
                        .show()
                }
            }
        }
        if (Build.VERSION.PREVIEW_SDK_INT != 0) {
            baseBinding.systemVersion.text = "${Build.VERSION.CODENAME} Preview (API ${Build.VERSION.SDK_INT})"
        } else {
            baseBinding.systemVersion.text = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        }
        baseBinding.rootPrivilege.text = getString(if (Shell.getShell().isRoot) R.string.yes_label else R.string.no_label)
        refreshSettingsSummary()
    }

    override fun onResume() {
        super.onResume()
        refreshSettingsSummary()
    }

    private fun refreshSettingsSummary() {
        val prefs = getSharedPreferences(AADisplayConfig.ConfigName, MODE_PRIVATE)
        baseBinding.locationSource.setText(
            if (AADisplayConfig.CarGpsOverrideEnabled.get(prefs)) R.string.info_location_car else R.string.info_location_device
        )
        baseBinding.mediaBarStatus.setText(
            if (AADisplayConfig.MediaBarEnabled.get(prefs)) R.string.status_on else R.string.status_off
        )
        baseBinding.carNavStatus.setText(
            if (AADisplayConfig.CarNavClusterEnabled.get(prefs)) R.string.status_on else R.string.status_off
        )
    }

    override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
        menuInflater.inflate(R.menu.menu_main, menu)
    }

    override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
        return when(menuItem.itemId) {
            R.id.settings -> {
                if(initXposed){
                    startActivity(Intent(this, SettingsActivity::class.java))
                } else {
                    Toast.makeText(this, R.string.need_LSPosed, Toast.LENGTH_LONG).show()
                }
                true
            }
            R.id.github -> {
                startActivity(Intent(Intent.ACTION_VIEW).apply {
                    data = "https://github.com/NoWay8610/AADisplayPlus".toUri()
                })
                true
            }
            else -> false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
    }
}
