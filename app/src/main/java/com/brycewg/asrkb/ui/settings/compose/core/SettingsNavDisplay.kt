/** Settings navigation host with a gentler start for forward transitions. */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.core

import androidx.compose.animation.core.EaseInOutCubic
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.NavEntryBuilder
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.transition.NavMotion
import top.yukonga.miuix.kmp.nav.transition.NavSettleSpec
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import top.yukonga.miuix.kmp.nav.transition.NavTransitions

@Composable
internal fun SettingsNavDisplay(
    backStack: NavBackStack,
    onBack: () -> Unit = { backStack.removeLastOrNull() },
    content: NavEntryBuilder.() -> Unit
) {
    val depth = backStack.size
    val previousDepth = remember(backStack) { intArrayOf(depth) }
    val transition = remember(backStack, depth) {
        if (depth > previousDepth[0]) settingsPushTransition else NavTransitions.MiuixDefault
    }
    SideEffect { previousDepth[0] = depth }

    NavDisplay(
        backStack = backStack,
        modifier = Modifier.fillMaxSize(),
        onBack = onBack,
        transition = transition,
        effects = NavDisplayEffects(cornerClipRadius = rememberNavSystemCornerRadius()),
        content = content
    )
}

private val settingsPushTransition = object : NavTransition by NavTransitions.MiuixDefault {
    // NavDisplay composes the destination after motion starts. Keep the first visible frame near the edge.
    override val motion = NavMotion(programmatic = NavSettleSpec.Tween(durationMillis = 470, easing = EaseInOutCubic))
}
