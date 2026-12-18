/**
 * 设置页 Compose 布局度量参数。
 *
 * 归属模块：ui/settings/compose/core
 */
package com.brycewg.asrkb.ui.settings.compose.core

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp

internal object SettingsLayoutMetrics {
    val ComponentSpacing = 18.dp
    val PageHorizontalPadding = ComponentSpacing
    val PageVerticalPadding = ComponentSpacing
    val SectionSpacing = ComponentSpacing
    val DetailSectionTitleHorizontalPadding = ComponentSpacing
    val DetailSectionTitleVerticalPadding = 8.dp
    val SectionContainerVerticalPadding = 0.dp
    val MaterialSectionItemSpacing = 2.dp
    val MaterialSectionElevation = 1.dp
    val SettingsPreferenceMinHeight = 56.dp
    val SettingsPreferenceIconSize = 24.dp
    val SettingsPreferenceTrailingMaxWidth = 140.dp
    val MaterialSectionShape = 28.dp
    val MaterialSectionInnerShape = 4.dp
    val SettingsPreferenceHorizontalPadding = ComponentSpacing
    val SettingsPreferenceVerticalPadding = 16.dp
    val SettingsPreferenceIconSpacing = 16.dp
    val SettingsPreferenceTrailingSpacing = 16.dp
    val PreferenceRowInsideMargin = PaddingValues(
        horizontal = SettingsPreferenceHorizontalPadding,
        vertical = SettingsPreferenceVerticalPadding
    )
    val MaterialListItemBuiltInHorizontalPadding = 16.dp
    val MaterialListItemHorizontalAdjustment = ComponentSpacing - MaterialListItemBuiltInHorizontalPadding
    val TextFieldCorner = 16.dp
    val TextFieldHorizontalPadding = ComponentSpacing
    val TextFieldVerticalPadding = ComponentSpacing / 2
    val TextFieldEdgePadding = ComponentSpacing
    val ActionButtonCorner = 16.dp
    val ActionButtonMinHeight = 40.dp
    val ActionButtonInsideHorizontalPadding = 16.dp
    val ActionButtonInsideVerticalPadding = 13.dp
    val ActionButtonRowHorizontalPadding = ComponentSpacing
    val ActionButtonRowBottomPadding = ComponentSpacing
    val ActionButtonSpacing = ComponentSpacing
    val ActionButtonIconSize = 18.dp
    val ActionButtonIconSpacing = 8.dp
    val ControlLabelHorizontalPadding = ComponentSpacing
    val ControlLabelVerticalPadding = 8.dp
    val ControlLabelSpacing = 16.dp
    val SliderHorizontalPadding = ComponentSpacing
    val SliderBottomPadding = ComponentSpacing / 2
    val SliderLastItemBottomPadding = ComponentSpacing
    val SheetHorizontalPadding = ComponentSpacing
    val SheetBottomPadding = ComponentSpacing
    val SheetTitleBottomPadding = ComponentSpacing

    /** Miuix 选择器自绘标题顶部留白。 */
    val SheetDialogTitleTopPadding = ComponentSpacing
    val SheetContentMaxHeight = 520.dp
    val SheetTopCorner = 28.dp
    val SheetActionButtonSpacing = ComponentSpacing
    val SheetGroupHeaderHorizontalPadding = ComponentSpacing
    val SheetGroupHeaderVerticalPadding = 8.dp
    val SheetSupportingTextHorizontalPadding = ComponentSpacing
    val SheetSupportingTextVerticalPadding = 8.dp
    val DialogMaxWidth = 360.dp
    val DialogContentMaxHeight = 420.dp
    val DialogCorner = 28.dp
    val DialogActionButtonSpacing = ComponentSpacing
    val DialogPaneHorizontalPadding = ComponentSpacing
    val DialogContentBottomPadding = ComponentSpacing
    val DialogProgressMaterialSpacing = 16.dp
    val DialogProgressMiuixSpacing = 12.dp
    val FeatureExplainerSectionSpacing = ComponentSpacing
    val FeatureExplainerDontShowSpacing = ComponentSpacing
    val FeatureExplainerIconVerticalPadding = 4.dp
    val FeatureExplainerLabelSpacing = 8.dp
    val TimingBarHeight = 10.dp
    val TimingBarCorner = 6.dp
    val TimingLegendSwatchSize = 10.dp
    val ChoiceTagTopPadding = 6.dp
    val ChoiceTagSpacing = 6.dp
    val ChoiceTagHorizontalPadding = 8.dp
    val ChoiceTagVerticalPadding = 2.dp
    val ProDialogElevation = 6.dp
    val ProDialogContentPadding = ComponentSpacing
    val ProDialogTinySpacing = 4.dp
    val ProDialogSmallSpacing = 8.dp
    val ProDialogSectionSpacing = ComponentSpacing
    val PaymentQrImageSize = 132.dp
    val PaymentQrCardCorner = 18.dp
    val PaymentQrImagePadding = 6.dp
    val PaymentEmailCardCorner = 20.dp
    val PaymentEmailPadding = 12.dp
    val PaymentSaveIconSize = 16.dp
    val SearchTopPadding = ComponentSpacing
    val SearchListVerticalPadding = ComponentSpacing
    val SearchResultSpacing = ComponentSpacing
    val SearchResultContentPadding = ComponentSpacing
    val SearchResultTextSpacing = 4.dp
    val SearchEmptyHorizontalPadding = ComponentSpacing
    val SearchResultElevation = 1.dp

    /** Material3 SearchBar 风格首页入口高度与圆角。 */
    val HomeSearchBarMinHeight = 56.dp
    val HomeSearchBarCorner = MaterialSectionShape
    val HomeSearchBarElevation = MaterialSectionElevation
    val HomeSearchBarHorizontalPadding = ComponentSpacing
    val HomeSearchBarIconSpacing = 12.dp
    val BackupSectionContentPadding = ComponentSpacing
    val BackupSectionContentSpacing = ComponentSpacing
    val AboutSectionContentTopPadding = ComponentSpacing
    val AboutSectionContentBottomPadding = AboutSectionContentTopPadding
    val BottomBarElevation = 3.dp
    val TopBarElevation = BottomBarElevation
    val BottomBarTopCorner = 28.dp
    val BottomBarMinHeight = 64.dp

    val PageContentPadding: PaddingValues
        get() = PaddingValues(
            horizontal = PageHorizontalPadding,
            vertical = PageVerticalPadding
        )

    @Composable
    fun pageContentPadding(scaffoldPadding: PaddingValues): PaddingValues {
        val layoutDirection = LocalLayoutDirection.current
        return PaddingValues(
            start = scaffoldPadding.calculateStartPadding(layoutDirection) + PageHorizontalPadding,
            top = scaffoldPadding.calculateTopPadding() + PageVerticalPadding,
            end = scaffoldPadding.calculateEndPadding(layoutDirection) + PageHorizontalPadding,
            bottom = scaffoldPadding.calculateBottomPadding() + PageVerticalPadding
        )
    }
}
