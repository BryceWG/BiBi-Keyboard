package com.brycewg.asrkb.ui

import android.content.Context
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.AsrVendorDisplayTag
import com.brycewg.asrkb.asr.AsrVendorRegistry
import com.brycewg.asrkb.asr.provider.AsrProviderRegistry
import com.brycewg.asrkb.asr.provider.ProviderDescriptor
import com.brycewg.asrkb.asr.provider.ProviderDisplayTag
import com.brycewg.asrkb.asr.provider.resolveText

/**
 * 统一提供 ASR 供应商的顺序、显示名与 UI 标签。
 */
object AsrVendorUi {
    /** Registry-backed 供应商顺序（设置页/菜单统一使用）。 */
    fun ordered(): List<AsrVendor> = AsrVendorRegistry.ordered().map { it.vendor }

    /** 指定 vendor 的多语言显示名。 */
    fun name(context: Context, v: AsrVendor): String = context.getString(displayNameResId(v))

    /**
     * 按稳定的 ProviderId（兼容旧别名）解析本地化显示名。
     * 未注册/已卸载的插件保留原始 ID，避免回退到旧 vendor。
     */
    fun providerName(context: Context, rawId: String): String {
        val canonicalId = AsrProviderRegistry.providerIdForLegacyId(rawId)
        val descriptor = canonicalId?.let { AsrProviderRegistry.descriptorFor(it) } ?: return rawId
        return descriptor.displayName.resolveText(context).takeIf { it.isNotBlank() } ?: rawId
    }

    internal fun providerName(context: Context, descriptor: ProviderDescriptor): String = descriptor.displayName.resolveText(context).takeIf { it.isNotBlank() } ?: descriptor.id.value

    /** 指定 vendor 的标签（用于选择器展示）。 */
    fun tags(v: AsrVendor): List<AsrVendorTag> = AsrVendorRegistry.descriptorFor(v).tags.map { it.toUiTag() }

    /** 统一 ProviderDescriptor 的标签（选择器复用既有 UI 标签映射）。 */
    internal fun tags(descriptor: ProviderDescriptor): List<AsrVendorTag> = tags(descriptor.tags)

    internal fun tags(displayTags: Set<ProviderDisplayTag>): List<AsrVendorTag> = displayTags.map { tag ->
        when (tag) {
            ProviderDisplayTag.ONLINE -> AsrVendorTag.Online
            ProviderDisplayTag.LOCAL -> AsrVendorTag.Local
            ProviderDisplayTag.RECOMMENDED -> AsrVendorTag.Recommended
            ProviderDisplayTag.STREAMING -> AsrVendorTag.Streaming
            ProviderDisplayTag.NON_STREAMING -> AsrVendorTag.NonStreaming
            ProviderDisplayTag.PSEUDO_STREAMING -> AsrVendorTag.PseudoStreaming
            ProviderDisplayTag.CUSTOM -> AsrVendorTag.Custom
            ProviderDisplayTag.CHINESE_DIALECT -> AsrVendorTag.ChineseDialect
            ProviderDisplayTag.RUSSIAN -> AsrVendorTag.Russian
            ProviderDisplayTag.ACCURATE -> AsrVendorTag.Accurate
        }
    }

    /** 顺序化的 (Vendor, 显示名) 列表 */
    fun pairs(context: Context): List<Pair<AsrVendor, String>> = ordered().map {
        it to
            name(context, it)
    }

    /** 顺序化的显示名列表 */
    fun names(context: Context): List<String> = ordered().map { name(context, it) }

    internal fun displayNameResId(v: AsrVendor): Int = AsrVendorRegistry.descriptorFor(v).displayNameResId

    private fun AsrVendorDisplayTag.toUiTag(): AsrVendorTag = when (this) {
        AsrVendorDisplayTag.Online -> AsrVendorTag.Online
        AsrVendorDisplayTag.Local -> AsrVendorTag.Local
        AsrVendorDisplayTag.Recommended -> AsrVendorTag.Recommended
        AsrVendorDisplayTag.Streaming -> AsrVendorTag.Streaming
        AsrVendorDisplayTag.NonStreaming -> AsrVendorTag.NonStreaming
        AsrVendorDisplayTag.PseudoStreaming -> AsrVendorTag.PseudoStreaming
        AsrVendorDisplayTag.Custom -> AsrVendorTag.Custom
        AsrVendorDisplayTag.ChineseDialect -> AsrVendorTag.ChineseDialect
        AsrVendorDisplayTag.Russian -> AsrVendorTag.Russian
        AsrVendorDisplayTag.Accurate -> AsrVendorTag.Accurate
    }
}
