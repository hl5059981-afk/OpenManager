/*
 * Copyright (c) 2026 OpenManager Mod
 * Licensed under GPL-3.0-or-later.
 */
package me.zhanghai.android.files.app

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PorterDuff
import android.view.View
import android.view.ViewGroup
import java.util.WeakHashMap

/**
 * Lightweight glass-like surface treatment. It deliberately tints only major UI surfaces;
 * text, icons, file thumbnails and interactive content are never alpha-dimmed.
 */
object LiquidGlassEffect {
    private val originalTints = WeakHashMap<View, ColorStateList?>()
    private val surfaceNames = setOf(
        "Toolbar", "MaterialToolbar", "MaterialCardView", "NavigationView",
        "BottomNavigationView", "TabLayout", "AppBarLayout", "Chip"
    )

    fun apply(root: View, enabled: Boolean) {
        visit(root) { view ->
            if (view.javaClass.simpleName !in surfaceNames || view.background == null) return@visit
            if (enabled) {
                if (!originalTints.containsKey(view)) {
                    originalTints[view] = view.backgroundTintList
                }
                val night = (view.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                val overlay = if (night) Color.argb(28, 255, 255, 255)
                    else Color.argb(22, 255, 255, 255)
                view.backgroundTintMode = PorterDuff.Mode.SRC_ATOP
                view.backgroundTintList = ColorStateList.valueOf(overlay)
                view.elevation = maxOf(view.elevation, view.resources.displayMetrics.density * 2f)
            } else if (originalTints.containsKey(view)) {
                view.backgroundTintList = originalTints.remove(view)
            }
        }
    }

    private inline fun visit(view: View, action: (View) -> Unit) {
        action(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) visit(view.getChildAt(index), action)
        }
    }
}
