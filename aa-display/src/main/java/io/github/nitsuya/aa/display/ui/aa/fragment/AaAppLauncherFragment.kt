package io.github.nitsuya.aa.display.ui.aa.fragment

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.github.duzhaokun123.template.bases.BaseFragment
import io.github.nitsuya.aa.display.CoreApi
import io.github.nitsuya.aa.display.R
import io.github.nitsuya.aa.display.databinding.FragmentAaAppLauncherBinding
import io.github.nitsuya.aa.display.databinding.ItemAaLauncherAppBinding
import io.github.nitsuya.aa.display.ui.aa.AaDisplayActivityKt
import io.github.nitsuya.aa.display.util.AADisplayConfig
import io.github.nitsuya.template.bases.runIO
import io.github.nitsuya.template.bases.runMain
import kotlin.math.abs

class AaAppLauncherFragment : BaseFragment<FragmentAaAppLauncherBinding>(FragmentAaAppLauncherBinding::class.java) {

    companion object {
        const val TAG = "AADisplay_AaAppLauncherFragment"
        const val FRAGMENT_TAG = "AppLauncher"
        const val ARG_TARGET_DISPLAY_ID = "target_display_id"
        const val RESULT_KEY_APP_LAUNCHED = "launcher_app_launched"
        const val RESULT_EXTRA_DISPLAY_ID = "display_id"
    }

    private data class LauncherAppItem(
        val packageName: String,
        val label: String,
        val icon: Drawable?,
    )

    private var targetDisplayId: Int = Display.INVALID_DISPLAY
    private lateinit var appAdapter: LauncherAppAdapter

    private fun notifyAppLaunched() {
        if (targetDisplayId > Display.DEFAULT_DISPLAY) {
            parentFragmentManager.setFragmentResult(
                RESULT_KEY_APP_LAUNCHED,
                Bundle().apply { putInt(RESULT_EXTRA_DISPLAY_ID, targetDisplayId) },
            )
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun initViews() {
        targetDisplayId = arguments?.getInt(ARG_TARGET_DISPLAY_ID, Display.INVALID_DISPLAY) ?: Display.INVALID_DISPLAY
        val widthDp = resources.configuration.screenWidthDp
        val spanCount = (widthDp / 160).coerceIn(3, 5)
        appAdapter = LauncherAppAdapter { item ->
            if (targetDisplayId > Display.DEFAULT_DISPLAY) {
                notifyAppLaunched()
                CoreApi.moveOrStartPackageOnDisplay(targetDisplayId, item.packageName, 0)
            }
            AaDisplayActivityKt.hideAppLauncher(parentFragmentManager)
        }

        baseBinding.rvLauncherApps.apply {
            layoutManager = GridLayoutManager(context, spanCount)
            adapter = appAdapter
            setOnTouchListener { v, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        v.setTag(R.id.drag_last_x, event.x)
                        v.setTag(R.id.drag_last_y, event.y)
                    }
                    MotionEvent.ACTION_UP -> {
                        val child = findChildViewUnder(event.x, event.y)
                        if (child == null &&
                            abs((v.getTag(R.id.drag_last_x) as? Float ?: 0f) - event.x) <= 8f &&
                            abs((v.getTag(R.id.drag_last_y) as? Float ?: 0f) - event.y) <= 8f
                        ) {
                            AaDisplayActivityKt.hideAppLauncher(parentFragmentManager)
                        }
                    }
                }
                false
            }
        }

        baseBinding.launcherOverlayRoot.setOnClickListener {
            AaDisplayActivityKt.hideAppLauncher(parentFragmentManager)
        }
        baseBinding.btnLauncherClose.setOnClickListener {
            AaDisplayActivityKt.hideAppLauncher(parentFragmentManager)
        }
    }

    override fun onResume() {
        super.onResume()
        val ctx = context ?: return
        val prefs = ctx.getSharedPreferences(AADisplayConfig.ConfigName, Context.MODE_PRIVATE)
        val packages = AADisplayConfig.BuiltinLauncherApps.get(prefs).toList()
        runIO {
            val pm = ctx.packageManager
            val loaded = packages.mapNotNull { pkg ->
                runCatching {
                    val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getApplicationInfo(pkg, 0)
                    }
                    val label = pm.getApplicationLabel(appInfo).toString().ifBlank { pkg }
                    val icon = runCatching { pm.getApplicationIcon(appInfo) }.getOrNull()
                    LauncherAppItem(packageName = pkg, label = label, icon = icon)
                }.getOrNull()
            }
            runMain {
                if (!isAdded) return@runMain
                appAdapter.submitList(loaded)
                if (loaded.isEmpty()) {
                    baseBinding.rvLauncherApps.visibility = View.GONE
                    baseBinding.tvLauncherEmpty.visibility = View.VISIBLE
                } else {
                    baseBinding.tvLauncherEmpty.visibility = View.GONE
                    baseBinding.rvLauncherApps.visibility = View.VISIBLE
                }
            }
        }
    }

    private class LauncherAppAdapter(
        private val onClick: (LauncherAppItem) -> Unit,
    ) : RecyclerView.Adapter<LauncherAppAdapter.ViewHolder>() {

        private var items: List<LauncherAppItem> = emptyList()

        fun submitList(newItems: List<LauncherAppItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemAaLauncherAppBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.binding.ivAppIcon.setImageDrawable(item.icon)
            holder.binding.tvAppLabel.text = item.label
            holder.itemView.setOnClickListener { onClick(item) }
        }

        override fun getItemCount(): Int = items.size

        class ViewHolder(val binding: ItemAaLauncherAppBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
