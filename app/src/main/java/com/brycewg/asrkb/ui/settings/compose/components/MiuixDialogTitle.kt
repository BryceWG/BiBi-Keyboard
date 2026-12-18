/** Miuix 弹窗自绘标题与说明，统一标题到内容、边框的 ComponentSpacing 间距。 */
package com.brycewg.asrkb.ui.settings.compose.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun MiuixDialogTitle(
    text: String,
    modifier: Modifier = Modifier,
    topPadding: Dp = 0.dp,
    horizontalPadding: Dp = 0.dp,
    bottomPadding: Dp = SettingsLayoutMetrics.SheetTitleBottomPadding
) {
    MiuixText(
        text = text,
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = horizontalPadding,
                top = topPadding,
                end = horizontalPadding,
                bottom = bottomPadding
            ),
        color = MiuixTheme.colorScheme.onBackground,
        textAlign = TextAlign.Center,
        fontWeight = FontWeight.Medium,
        style = MiuixTheme.textStyles.title4
    )
}

@Composable
internal fun MiuixDialogSummary(
    text: String,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 0.dp,
    bottomPadding: Dp = SettingsLayoutMetrics.SheetTitleBottomPadding
) {
    MiuixText(
        text = text,
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = horizontalPadding,
                end = horizontalPadding,
                bottom = bottomPadding
            ),
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
        textAlign = TextAlign.Center,
        style = MiuixTheme.textStyles.body1
    )
}
