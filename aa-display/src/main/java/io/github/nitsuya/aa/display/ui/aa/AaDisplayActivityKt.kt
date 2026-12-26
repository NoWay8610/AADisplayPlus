package io.github.nitsuya.aa.display.ui.aa

import android.os.Bundle
import android.view.Display
import android.view.Window
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.add
import androidx.fragment.app.commit
import io.github.nitsuya.aa.display.CoreApi
import io.github.nitsuya.aa.display.R
import io.github.nitsuya.aa.display.ui.aa.fragment.AaAppLauncherFragment
import io.github.nitsuya.aa.display.ui.aa.fragment.AaMainFragment
import io.github.nitsuya.aa.display.ui.aa.fragment.AaRecentTaskFragment
import java.lang.ref.WeakReference

object AaDisplayActivityKt {

    @Volatile
    private var currentWindowRef: WeakReference<Window>? = null

    fun setCurrentWindow(window: Window?) {
        currentWindowRef = window?.let { WeakReference(it) }
    }

    fun currentWindow(): Window? = currentWindowRef?.get()

    fun pressKey(action: Int){
        CoreApi.pressKey(action)
    }

    fun toggleDisplayPower(){
        CoreApi.toggleDisplayPower()
    }

    fun toast(msg: String){
        CoreApi.toast(msg)
    }

    fun showMain(fragmentManager: FragmentManager){
        fragmentManager.commit {
            setReorderingAllowed(true)
            add<AaMainFragment>(R.id.fragment_container_view)
        }
    }

    fun showRecentTask(fragmentManager: FragmentManager, targetDisplayId: Int = Display.INVALID_DISPLAY){
        hideAppLauncher(fragmentManager)
        val fragment = fragmentManager.findFragmentByTag("RecentTask")
        if(fragment == null){
            val args = Bundle().apply {
                putInt(AaRecentTaskFragment.ARG_TARGET_DISPLAY_ID, targetDisplayId)
            }
            fragmentManager.commit {
                setReorderingAllowed(true)
                add<AaRecentTaskFragment>(R.id.fragment_container_view, "RecentTask", args = args)
            }
        } else {
            hideRecentTask(fragmentManager)
        }
    }

    fun hideRecentTask(fragmentManager: FragmentManager){
        val fragment = fragmentManager.findFragmentByTag("RecentTask") ?: return
        fragmentManager.commit {
            setReorderingAllowed(true)
            remove(fragment)
        }
    }

    fun showAppLauncher(fragmentManager: FragmentManager, targetDisplayId: Int = Display.INVALID_DISPLAY){
        hideRecentTask(fragmentManager)
        val fragment = fragmentManager.findFragmentByTag(AaAppLauncherFragment.FRAGMENT_TAG)
        if(fragment == null){
            val args = Bundle().apply {
                putInt(AaAppLauncherFragment.ARG_TARGET_DISPLAY_ID, targetDisplayId)
            }
            fragmentManager.commit {
                setReorderingAllowed(true)
                add<AaAppLauncherFragment>(R.id.fragment_container_view, AaAppLauncherFragment.FRAGMENT_TAG, args = args)
            }
        } else {
            hideAppLauncher(fragmentManager)
        }
    }

    fun hideAppLauncher(fragmentManager: FragmentManager){
        val fragment = fragmentManager.findFragmentByTag(AaAppLauncherFragment.FRAGMENT_TAG) ?: return
        fragmentManager.commit {
            setReorderingAllowed(true)
            remove(fragment)
        }
    }

}