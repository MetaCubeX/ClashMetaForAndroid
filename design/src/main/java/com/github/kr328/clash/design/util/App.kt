package com.github.kr328.clash.design.util

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import com.github.kr328.clash.common.compat.foreground
import com.github.kr328.clash.design.model.AppInfo

fun PackageInfo.toAppInfo(pm: PackageManager, loadIcon: Boolean = true): AppInfo {
    val info = applicationInfo!!
    return AppInfo(
        packageName = packageName,
        icon = if (loadIcon) info.loadIcon(pm).foreground() else null,
        label = info.loadLabel(pm).toString(),
        installTime = firstInstallTime,
        updateDate = lastUpdateTime,
    )
}
