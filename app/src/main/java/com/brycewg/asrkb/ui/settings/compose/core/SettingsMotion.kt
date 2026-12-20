/**
 * 设置页 Compose 动效参数。
 *
 * 归属模块：ui/settings/compose/core
 */
package com.brycewg.asrkb.ui.settings.compose.core

import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween

internal object SettingsMotion {
    const val PAGER_BASE_MILLIS = 100
    const val PAGER_MILLIS_PER_PAGE = 100
    const val PAGER_MINIMUM_DISTANCE_PAGES = 2

    fun pagerSpec(distancePages: Int): FiniteAnimationSpec<Float> = tween(
        durationMillis = PAGER_BASE_MILLIS +
            PAGER_MILLIS_PER_PAGE * distancePages.coerceAtLeast(PAGER_MINIMUM_DISTANCE_PAGES),
        easing = EaseInOut
    )
}
