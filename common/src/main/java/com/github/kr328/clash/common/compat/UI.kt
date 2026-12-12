@file:Suppress("DEPRECATION")

package com.github.kr328.clash.common.compat

import android.annotation.TargetApi
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.view.WindowManager

fun Window.configureSystemBars(disableForceDark: Boolean = true) {
    if (disableForceDark && Build.VERSION.SDK_INT >= 29) {
        decorView.isForceDarkAllowed = false
    }
    if (Build.VERSION.SDK_INT >= 30) {
        setDecorFitsSystemWindows(false)
    } else {
        decorView.systemUiVisibility = decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }
    if (Build.VERSION.SDK_INT >= 28) {
        attributes.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
}

@TargetApi(23)
fun Window.setLightStatusBarsCompat(light: Boolean) =
    setLightBar(light, APPEARANCE_LIGHT_STATUS_BARS, View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR)

@TargetApi(27)
fun Window.setLightNavigationBarCompat(light: Boolean) =
    setLightBar(light, APPEARANCE_LIGHT_NAVIGATION_BARS, View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)

private fun Window.setLightBar(light: Boolean, appearance: Int, flag: Int) {
    if (Build.VERSION.SDK_INT >= 30) {
        decorView.windowInsetsController?.setSystemBarsAppearance(if (light) appearance else 0, appearance)
    } else {
        val flags = decorView.systemUiVisibility
        decorView.systemUiVisibility = if (light) flags or flag else flags and flag.inv()
    }
}
