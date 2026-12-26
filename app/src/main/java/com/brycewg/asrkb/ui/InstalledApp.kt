/**
 * 为设置中的应用选择器提供包名、名称和图标所需的应用信息。
 */
package com.brycewg.asrkb.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.text.Collator

internal data class InstalledApp(
    val packageName: String,
    val label: String,
    val applicationInfo: ApplicationInfo?
)

internal fun PackageManager.findInstalledAppInfo(packageName: String): ApplicationInfo? = try {
    getApplicationInfo(packageName, 0)
} catch (_: PackageManager.NameNotFoundException) {
    // 应用可能已卸载，或不在系统允许查询的应用范围内。
    null
}

internal fun listSelectableApps(
    context: Context,
    selectedPackages: Set<String>
): List<InstalledApp> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val apps = pm.queryIntentActivities(launcher, 0)
        .asSequence()
        .map { it.activityInfo.applicationInfo }
        .filter { it.packageName != context.packageName }
        .distinctBy { it.packageName }
        .map { InstalledApp(it.packageName, it.loadLabel(pm).toString(), it) }
        .toList()
        .sortedWith(compareBy(Collator.getInstance()) { it.label })
    val unlistedPackages = selectedPackages - apps.map { it.packageName }.toSet()
    return apps + unlistedPackages.sorted().map { pkg ->
        val info = pm.findInstalledAppInfo(pkg)
        InstalledApp(pkg, info?.loadLabel(pm)?.toString() ?: pkg, info)
    }
}
