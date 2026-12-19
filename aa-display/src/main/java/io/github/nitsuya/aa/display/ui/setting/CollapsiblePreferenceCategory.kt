package io.github.nitsuya.aa.display.ui.setting

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.Keep
import androidx.core.graphics.ColorUtils
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceViewHolder
import com.google.android.material.color.MaterialColors
import io.github.nitsuya.aa.display.R

@Keep
class CollapsiblePreferenceCategory @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : PreferenceCategory(context, attrs) {

    companion object {
        const val UI_PREFS_NAME = "aadisplay_ui_state"
        const val DEFAULT_EXPANDED_KEY = "CategoryBase"
        private val NON_COLLAPSIBLE_KEYS = setOf("CategoryAbout", "CategoryCredit")

        fun isCollapsibleKey(key: String?): Boolean = key !in NON_COLLAPSIBLE_KEYS

        fun defaultExpandedForKey(key: String?): Boolean = !isCollapsibleKey(key) || key == DEFAULT_EXPANDED_KEY

        fun prefKeyFor(key: String): String = "category_expanded_$key"
    }

    val isCollapsible: Boolean
        get() = isCollapsibleKey(key)

    var isExpanded: Boolean = defaultExpandedForKey(key)
        private set

    init {
        layoutResource = R.layout.pref_collapsible_category
        loadExpandedState()
    }

    private fun loadExpandedState() {
        if (!isCollapsible) {
            isExpanded = true
            return
        }
        val defaultVal = defaultExpandedForKey(key)
        val k = key ?: run {
            isExpanded = defaultVal
            return
        }
        val uiPrefs = context.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
        isExpanded = uiPrefs.getBoolean(prefKeyFor(k), defaultVal)
    }

    override fun onAttached() {
        super.onAttached()
        loadExpandedState()
        applyChildrenVisibility()
    }

    override fun addPreference(preference: Preference): Boolean {
        val added = super.addPreference(preference)
        if (added) {
            preference.isVisible = isExpanded
        }
        return added
    }

    private fun applyChildrenVisibility() {
        for (i in 0 until preferenceCount) {
            getPreference(i).isVisible = isExpanded
        }
    }

    fun toggleExpanded() {
        if (!isCollapsible) return
        isExpanded = !isExpanded
        key?.let { k ->
            context.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(prefKeyFor(k), isExpanded)
                .apply()
        }
        applyChildrenVisibility()
        notifyChanged()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val density = context.resources.displayMetrics.density
        val radiusPx = 14f * density
        val headerBg = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSecondaryContainer,
            Color.LTGRAY,
        )
        val headerFg = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOnSecondaryContainer,
            Color.BLACK,
        )
        val hasVisibleChildren = isExpanded && (0 until preferenceCount).any { getPreference(it).isVisible }
        val bottomRadius = if (hasVisibleChildren) 0f else radiusPx
        val bg = GradientDrawable().apply {
            setColor(headerBg)
            cornerRadii = floatArrayOf(
                radiusPx, radiusPx,
                radiusPx, radiusPx,
                bottomRadius, bottomRadius,
                bottomRadius, bottomRadius,
            )
        }

        val headerContainer = holder.findViewById(R.id.category_header_container) ?: holder.itemView
        headerContainer.background = bg
        if (isCollapsible) {
            headerContainer.isClickable = true
            headerContainer.isFocusable = true
            headerContainer.setOnClickListener { toggleExpanded() }
        } else {
            headerContainer.setOnClickListener(null)
            headerContainer.isClickable = false
            headerContainer.isFocusable = false
        }

        (holder.findViewById(R.id.iv_category_icon) as? ImageView)?.apply {
            val categoryIcon = icon
            if (categoryIcon != null) {
                visibility = View.VISIBLE
                setImageDrawable(categoryIcon)
                setColorFilter(headerFg)
            } else {
                visibility = View.GONE
            }
        }
        (holder.findViewById(android.R.id.title) as? TextView)?.setTextColor(headerFg)
        (holder.findViewById(android.R.id.summary) as? TextView)?.setTextColor(
            ColorUtils.setAlphaComponent(headerFg, 204)
        )
        (holder.findViewById(R.id.iv_expand_arrow) as? ImageView)?.apply {
            if (isCollapsible) {
                visibility = View.VISIBLE
                setColorFilter(headerFg)
                rotation = if (isExpanded) 180f else 0f
            } else {
                visibility = View.GONE
            }
        }
    }
}
