package io.github.nitsuya.aa.display.ui.setting

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.nitsuya.aa.display.R
import io.github.nitsuya.aa.display.databinding.DialogAppPickerBinding
import io.github.nitsuya.aa.display.databinding.ItemAppPickerBinding
import io.github.nitsuya.aa.display.util.BuiltinLauncherPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

object AppPickerDialog {

    data class AppEntry(
        val label: String,
        val packageName: String,
        val icon: Drawable?,
        val isNone: Boolean = false,
        val isBuiltin: Boolean = false,
    )

    data class PackageDisplayInfo(
        val label: String?,
        val packageName: String,
        val icon: Drawable?,
    )

    fun resolvePackageDisplay(context: Context, packageName: String?): PackageDisplayInfo {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) {
            return PackageDisplayInfo(label = null, packageName = "", icon = null)
        }
        if (BuiltinLauncherPolicy.isBuiltinLauncher(pkg)) {
            return PackageDisplayInfo(
                label = context.getString(R.string.app_picker_builtin_launcher_title),
                packageName = BuiltinLauncherPolicy.BUILTIN_LAUNCHER_VALUE,
                icon = ContextCompat.getDrawable(context, R.drawable.ic_builtin_launcher_24),
            )
        }
        val lookupPkg = pkg.substringBefore("/").trim()
        val pm = context.packageManager
        val appInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(lookupPkg, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(lookupPkg, 0)
            }
        }.getOrNull() ?: return PackageDisplayInfo(label = null, packageName = pkg, icon = null)

        val label = runCatching {
            pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() }
        }.getOrNull()
        val icon = runCatching {
            val rawIcon = pm.getApplicationIcon(appInfo)
            val sizePx = (36 * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
            BitmapDrawable(context.resources, rawIcon.toBitmap(sizePx, sizePx))
        }.getOrNull()

        return PackageDisplayInfo(label = label, packageName = pkg, icon = icon)
    }

    fun formatPackageSummary(context: Context, display: PackageDisplayInfo): CharSequence {
        if (display.packageName.isEmpty()) {
            return context.getString(R.string.app_picker_not_set)
        }
        if (BuiltinLauncherPolicy.isBuiltinLauncher(display.packageName)) {
            return SpannableStringBuilder().apply {
                append(display.label ?: context.getString(R.string.app_picker_builtin_launcher_title))
                append("\n")
                val summaryStart = length
                append(context.getString(R.string.app_picker_builtin_launcher_summary))
                setSpan(RelativeSizeSpan(0.85f), summaryStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        if (!display.label.isNullOrBlank()) {
            return SpannableStringBuilder().apply {
                append(display.label)
                append("\n")
                val pkgStart = length
                append(display.packageName)
                setSpan(RelativeSizeSpan(0.85f), pkgStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return context.getString(R.string.app_picker_summary_not_installed, display.packageName)
    }

    fun formatPackageSummary(context: Context, packageName: String?): CharSequence =
        formatPackageSummary(context, resolvePackageDisplay(context, packageName))

    fun show(
        context: Context,
        title: CharSequence,
        currentPackage: String?,
        allowEmpty: Boolean = true,
        allowBuiltinLauncher: Boolean = false,
        onSelected: (String) -> Unit
    ) {
        val binding = DialogAppPickerBinding.inflate(LayoutInflater.from(context))
        val currentNormalized = currentPackage?.trim().orEmpty()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        var allEntries: List<AppEntry> = emptyList()

        lateinit var dialog: androidx.appcompat.app.AlertDialog
        val adapter = AppListAdapter(currentNormalized) { entry ->
            onSelected(entry.packageName)
            dialog.dismiss()
        }

        binding.rvApps.layoutManager = LinearLayoutManager(context)
        binding.rvApps.adapter = adapter

        fun applyFilter(queryText: String) {
            if (binding.progressBar.visibility == View.VISIBLE) return
            val q = queryText.trim().lowercase(Locale.ROOT)
            val filtered = if (q.isEmpty()) {
                allEntries
            } else {
                allEntries.filter { entry ->
                    entry.label.lowercase(Locale.ROOT).contains(q) ||
                        entry.packageName.lowercase(Locale.ROOT).contains(q)
                }
            }
            adapter.submitList(filtered)
            if (filtered.isEmpty()) {
                binding.rvApps.visibility = View.GONE
                binding.tvEmpty.visibility = View.VISIBLE
            } else {
                binding.tvEmpty.visibility = View.GONE
                binding.rvApps.visibility = View.VISIBLE
            }
        }

        binding.etSearch.doAfterTextChanged { editable ->
            applyFilter(editable?.toString().orEmpty())
        }

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(binding.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.app_picker_manual_input) { _, _ ->
                showManualInputDialog(context, title, currentNormalized, onSelected)
            }
            .create()

        dialog.setOnDismissListener {
            scope.cancel()
        }

        dialog.show()

        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                loadApps(context, allowEmpty, allowBuiltinLauncher)
            }
            allEntries = loaded
            binding.progressBar.visibility = View.GONE
            applyFilter(binding.etSearch.text?.toString().orEmpty())
        }
    }

    fun showMultiSelect(
        context: Context,
        title: CharSequence,
        selectedPackages: Collection<String>,
        onConfirmed: (List<String>) -> Unit,
    ) {
        val binding = DialogAppPickerBinding.inflate(LayoutInflater.from(context))
        val selectedSet = LinkedHashSet<String>(BuiltinLauncherPolicy.parsePackageList(BuiltinLauncherPolicy.serializePackageList(selectedPackages)))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        var allEntries: List<AppEntry> = emptyList()

        val adapter = MultiSelectAppListAdapter(selectedSet)
        binding.rvApps.layoutManager = LinearLayoutManager(context)
        binding.rvApps.adapter = adapter

        fun applyFilter(queryText: String) {
            if (binding.progressBar.visibility == View.VISIBLE) return
            val q = queryText.trim().lowercase(Locale.ROOT)
            val filtered = if (q.isEmpty()) {
                allEntries
            } else {
                allEntries.filter { entry ->
                    entry.label.lowercase(Locale.ROOT).contains(q) ||
                        entry.packageName.lowercase(Locale.ROOT).contains(q)
                }
            }
            adapter.submitList(filtered)
            if (filtered.isEmpty()) {
                binding.rvApps.visibility = View.GONE
                binding.tvEmpty.visibility = View.VISIBLE
            } else {
                binding.tvEmpty.visibility = View.GONE
                binding.rvApps.visibility = View.VISIBLE
            }
        }

        binding.etSearch.doAfterTextChanged { editable ->
            applyFilter(editable?.toString().orEmpty())
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(binding.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.app_picker_clear_selection, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                onConfirmed(selectedSet.toList())
            }
            .create()

        dialog.setOnDismissListener {
            scope.cancel()
        }

        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            selectedSet.clear()
            adapter.notifyDataSetChanged()
        }

        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val base = loadApps(context, allowEmpty = false, allowBuiltinLauncher = false, launcherOnly = true)
                val selectedItems = base.filter { selectedSet.contains(it.packageName) }
                val unselectedItems = base.filter { !selectedSet.contains(it.packageName) }
                selectedItems + unselectedItems
            }
            allEntries = loaded
            binding.progressBar.visibility = View.GONE
            applyFilter(binding.etSearch.text?.toString().orEmpty())
        }
    }

    private fun showManualInputDialog(
        context: Context,
        title: CharSequence,
        currentPackage: String,
        onSelected: (String) -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        val horizontalMargin = (20 * density).toInt()
        val verticalMargin = (8 * density).toInt()

        val editText = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            setHint(R.string.app_picker_manual_input_hint)
            setText(currentPackage)
            setSelection(text.length)
        }

        val container = FrameLayout(context).apply {
            setPadding(horizontalMargin, verticalMargin, horizontalMargin, 0)
            addView(editText)
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                onSelected(editText.text?.toString()?.trim().orEmpty())
            }
            .show()
    }

    private fun loadApps(
        context: Context,
        allowEmpty: Boolean,
        allowBuiltinLauncher: Boolean = false,
        launcherOnly: Boolean = false,
    ): List<AppEntry> {
        val pm = context.packageManager
        val byPackage = LinkedHashMap<String, AppEntry>()

        val queries = if (launcherOnly) {
            listOf(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER))
        } else {
            listOf(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            )
        }

        for (intent in queries) {
            val resolved: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
            for (info in resolved) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (byPackage.containsKey(pkg)) continue
                val label = runCatching { info.loadLabel(pm).toString() }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: pkg
                val icon = runCatching { info.loadIcon(pm) }.getOrNull()
                byPackage[pkg] = AppEntry(label = label, packageName = pkg, icon = icon)
            }
        }

        val collator = Collator.getInstance()
        val sorted = byPackage.values.sortedWith { a, b ->
            val cmp = collator.compare(a.label, b.label)
            if (cmp != 0) cmp else a.packageName.compareTo(b.packageName)
        }

        val header = ArrayList<AppEntry>(2)
        if (allowBuiltinLauncher) {
            header += AppEntry(
                label = context.getString(R.string.app_picker_builtin_launcher_title),
                packageName = BuiltinLauncherPolicy.BUILTIN_LAUNCHER_VALUE,
                icon = ContextCompat.getDrawable(context, R.drawable.ic_builtin_launcher_24),
                isBuiltin = true,
            )
        }
        if (allowEmpty) {
            header += AppEntry(
                label = context.getString(R.string.app_picker_none_title),
                packageName = "",
                icon = null,
                isNone = true
            )
        }
        return if (header.isEmpty()) sorted else header + sorted
    }

    private class AppListAdapter(
        private val selectedPackage: String,
        private val onClick: (AppEntry) -> Unit
    ) : RecyclerView.Adapter<AppListAdapter.ViewHolder>() {

        private var items: List<AppEntry> = emptyList()

        fun submitList(newItems: List<AppEntry>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemAppPickerBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            val context = holder.itemView.context
            holder.binding.tvLabel.text = item.label
            if (item.isNone) {
                holder.binding.ivIcon.setImageDrawable(null)
                holder.binding.ivIcon.visibility = View.INVISIBLE
                holder.binding.tvPackage.text = context.getString(R.string.app_picker_none_summary)
            } else if (item.isBuiltin) {
                holder.binding.ivIcon.visibility = View.VISIBLE
                holder.binding.ivIcon.setImageDrawable(item.icon)
                holder.binding.tvPackage.text = context.getString(R.string.app_picker_builtin_launcher_summary)
            } else {
                holder.binding.ivIcon.visibility = View.VISIBLE
                holder.binding.ivIcon.setImageDrawable(item.icon)
                holder.binding.tvPackage.text = item.packageName
            }
            val isSelected = item.packageName == selectedPackage
            holder.binding.ivSelected.visibility = if (isSelected) View.VISIBLE else View.GONE
            holder.itemView.setOnClickListener { onClick(item) }
        }

        override fun getItemCount(): Int = items.size

        class ViewHolder(val binding: ItemAppPickerBinding) : RecyclerView.ViewHolder(binding.root)
    }

    private class MultiSelectAppListAdapter(
        private val selectedSet: LinkedHashSet<String>,
    ) : RecyclerView.Adapter<MultiSelectAppListAdapter.ViewHolder>() {

        private var items: List<AppEntry> = emptyList()

        fun submitList(newItems: List<AppEntry>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemAppPickerBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.binding.tvLabel.text = item.label
            holder.binding.ivIcon.visibility = View.VISIBLE
            holder.binding.ivIcon.setImageDrawable(item.icon)
            holder.binding.tvPackage.text = item.packageName
            holder.binding.ivSelected.visibility = if (selectedSet.contains(item.packageName)) View.VISIBLE else View.GONE
            holder.itemView.setOnClickListener {
                if (selectedSet.contains(item.packageName)) {
                    selectedSet.remove(item.packageName)
                } else {
                    selectedSet.add(item.packageName)
                }
                val adapterPos = holder.bindingAdapterPosition
                if (adapterPos != RecyclerView.NO_POSITION) {
                    notifyItemChanged(adapterPos)
                } else {
                    notifyDataSetChanged()
                }
            }
        }

        override fun getItemCount(): Int = items.size

        class ViewHolder(val binding: ItemAppPickerBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
