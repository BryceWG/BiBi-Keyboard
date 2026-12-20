/**
 * 预测性返回手势的系统 ApplicationInfo 开关兼容处理。
 *
 * 归属模块：ui
 */
package com.brycewg.asrkb.ui

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.util.Log
import com.brycewg.asrkb.store.debug.DebugLogManager
import org.lsposed.hiddenapibypass.HiddenApiBypass

internal object PredictiveBackCompat {
    private const val TAG = "PredictiveBackCompat"
    private const val EXEMPTION =
        "Landroid/content/pm/ApplicationInfo;->setEnableOnBackInvokedCallback"

    fun apply(context: Context, enabled: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        try {
            HiddenApiBypass.addHiddenApiExemptions(EXEMPTION)
            val method = ApplicationInfo::class.java.getDeclaredMethod(
                "setEnableOnBackInvokedCallback",
                Boolean::class.javaPrimitiveType
            )
            method.isAccessible = true
            method.invoke(context.applicationInfo, enabled)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not configure predictive back", t)
            DebugLogManager.logWarning(
                context,
                "app",
                "predictive_back_apply_failed",
                t,
                mapOf("sdk" to Build.VERSION.SDK_INT, "enabled" to enabled)
            )
        }
    }
}
