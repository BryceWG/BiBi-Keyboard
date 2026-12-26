/**
 * 为悬浮球兼容写入菜单解析应用名称。
 */
package com.brycewg.asrkb.ui.floating

import android.content.pm.PackageManager
import com.brycewg.asrkb.ui.findInstalledAppInfo

internal fun PackageManager.floatingWriteAppLabel(packageName: String): String? = findInstalledAppInfo(packageName)
    ?.loadLabel(this)
    ?.toString()
