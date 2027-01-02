package io.github.nitsuya.aa.display.ui.main

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import io.github.nitsuya.aa.display.util.ControllerPanelState
import io.github.nitsuya.aa.display.util.ControllerPositionPolicy
import io.github.nitsuya.template.bases.getAttr
import io.github.nitsuya.template.bases.runIO
import io.github.nitsuya.template.bases.runMain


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
    private val controllerPollHandler = Handler(Looper.getMainLooper())
    private val controllerPollRunnable = object : Runnable {
        override fun run() {
            refreshControllerState()
            controllerPollHandler.postDelayed(this, 1_000L)
        }
    }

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
        setupControllerCard()
    }

    private fun setupControllerCard() {
        baseBinding.btnCtrlExtinguish.setOnClickListener {
            dispatchControllerAction(ControllerPositionPolicy.ACTION_EXTINGUISH)
        }
        baseBinding.btnCtrlDisconnectType.setOnClickListener {
            dispatchControllerAction(ControllerPositionPolicy.ACTION_TOGGLE_DISCONNECT_TYPE)
        }
        baseBinding.btnCtrlDestroyTime.setOnClickListener {
            dispatchControllerAction(ControllerPositionPolicy.ACTION_CANCEL_DESTROY_TIMER)
        }
        baseBinding.btnCtrlExitDisplay.setOnClickListener {
            dispatchControllerAction(ControllerPositionPolicy.ACTION_EXIT_DISPLAY)
        }
        baseBinding.btnCtrlMirrorDisplay.setOnClickListener {
            dispatchControllerAction(ControllerPositionPolicy.ACTION_SHOW_MIRROR)
        }
        renderControllerState(ControllerPanelState.INACTIVE)
    }

    private fun dispatchControllerAction(action: Int) {
        if (!initXposed) return
        runIO {
            CoreApi.performControllerAction(action)
            val state = ControllerPositionPolicy.decodeControllerState(CoreApi.getControllerState())
            runMain { renderControllerState(state) }
        }
    }

    private fun refreshControllerState() {
        if (!initXposed) {
            renderControllerState(ControllerPanelState.INACTIVE)
            return
        }
        runIO {
            val state = ControllerPositionPolicy.decodeControllerState(CoreApi.getControllerState())
            runMain { renderControllerState(state) }
        }
    }

    private fun setButtonEnabledState(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else 0.4f
    }

    private fun renderControllerState(state: ControllerPanelState) {
        if (isFinishing || isDestroyed) return
        baseBinding.apply {
            if (!initXposed || !state.displayActive) {
                tvControllerStatus.setText(R.string.main_controller_status_disconnected)
                btnCtrlExtinguish.visibility = View.VISIBLE
                btnCtrlDisconnectType.visibility = View.VISIBLE
                btnCtrlDestroyTime.visibility = View.GONE
                btnCtrlExitDisplay.visibility = View.GONE
                btnCtrlMirrorDisplay.visibility = View.VISIBLE
                ivCtrlDisconnectType.setImageResource(R.drawable.ic_motion_photos_auto_24)
                tvCtrlDisconnectType.setText(R.string.main_controller_btn_delay_exit)
                setButtonEnabledState(btnCtrlExtinguish, false)
                setButtonEnabledState(btnCtrlDisconnectType, false)
                setButtonEnabledState(btnCtrlMirrorDisplay, false)
                return
            }

            btnCtrlExtinguish.visibility = View.VISIBLE
            setButtonEnabledState(btnCtrlExtinguish, state.screenOffEnabled)
            btnCtrlMirrorDisplay.visibility = View.VISIBLE
            setButtonEnabledState(btnCtrlMirrorDisplay, true)

            if (state.connected) {
                tvControllerStatus.setText(R.string.main_controller_status_connected)
                btnCtrlDestroyTime.visibility = View.GONE
                btnCtrlExitDisplay.visibility = View.GONE
                if (state.delayDestroyEnabled) {
                    btnCtrlDisconnectType.visibility = View.VISIBLE
                    setButtonEnabledState(btnCtrlDisconnectType, true)
                    if (state.disconnectType == ControllerPositionPolicy.DISCONNECT_SUSPEND) {
                        ivCtrlDisconnectType.setImageResource(R.drawable.ic_motion_photos_pause_24)
                        tvCtrlDisconnectType.setText(R.string.main_controller_btn_suspend)
                    } else {
                        ivCtrlDisconnectType.setImageResource(R.drawable.ic_motion_photos_auto_24)
                        tvCtrlDisconnectType.setText(R.string.main_controller_btn_delay_exit)
                    }
                } else {
                    btnCtrlDisconnectType.visibility = View.GONE
                }
            } else {
                btnCtrlDisconnectType.visibility = View.GONE
                if (state.remainingDestroySec >= 0) {
                    tvControllerStatus.text = getString(R.string.main_controller_status_countdown, state.remainingDestroySec)
                    btnCtrlDestroyTime.visibility = View.VISIBLE
                    tvCtrlDestroyTime.text = "${state.remainingDestroySec}s"
                    setButtonEnabledState(btnCtrlDestroyTime, true)
                    btnCtrlExitDisplay.visibility = View.GONE
                } else {
                    tvControllerStatus.setText(R.string.main_controller_status_suspend)
                    btnCtrlDestroyTime.visibility = View.GONE
                    btnCtrlExitDisplay.visibility = View.VISIBLE
                    setButtonEnabledState(btnCtrlExitDisplay, true)
                }
            }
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
        controllerPollHandler.removeCallbacks(controllerPollRunnable)
        controllerPollHandler.post(controllerPollRunnable)
    }

    override fun onPause() {
        controllerPollHandler.removeCallbacks(controllerPollRunnable)
        super.onPause()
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
