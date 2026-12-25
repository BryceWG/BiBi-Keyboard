// Provider icon badge shared by settings list rows with bundled, remote, and placeholder states.
package com.brycewg.asrkb.ui.settings.compose.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brycewg.asrkb.asr.plugin.PluginIconCache
import com.brycewg.asrkb.asr.provider.PluginIconSpec
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.LocalBibiSettingsDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ProviderIconBadge(
    uiMode: BibiUiMode,
    icon: PluginIconSpec?,
    isLocal: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp
) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val isDark = LocalBibiSettingsDark.current
    val revision by PluginIconCache.revision.collectAsStateWithLifecycle()
    val assetPath = remember(icon, isDark) { icon?.preferredAsset(isDark) }
    val remoteUrl = remember(icon, isDark) { icon?.preferredUrl(isDark) }
    val image by produceState<ImageBitmap?>(
        initialValue = null,
        assetPath,
        remoteUrl,
        revision
    ) {
        value = null
        if (assetPath != null) {
            val bundled = withContext(Dispatchers.IO) {
                PluginIconCache.loadBundledAsset(appContext, assetPath)
            }
            if (bundled != null) {
                value = bundled
                return@produceState
            }
        }
        if (remoteUrl != null) {
            value = PluginIconCache.loadRemoteIcon(appContext, remoteUrl)
        }
    }
    val shape = RoundedCornerShape(10.dp)
    val containerColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.surfaceVariant
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.surfaceVariant
    }
    val contentColor = when (uiMode) {
        BibiUiMode.Material -> MaterialTheme.colorScheme.onSurfaceVariant
        BibiUiMode.Miuix -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(containerColor),
        contentAlignment = Alignment.Center
    ) {
        val loaded = image
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
                contentScale = ContentScale.Fit
            )
        } else {
            val placeholder = if (isLocal) Icons.Rounded.Memory else Icons.Rounded.Cloud
            // Memory 图形仅占 24dp viewport 的 18/24（75%），铺满容器后可见内容才与品牌 WebP
            // 的内容盒齐平；Cloud 横向已占满 100%，保留内缩避免贴边过大。
            val iconModifier = if (isLocal) {
                Modifier.fillMaxSize()
            } else {
                Modifier.size(size - 6.dp)
            }
            when (uiMode) {
                BibiUiMode.Material -> Icon(
                    imageVector = placeholder,
                    contentDescription = null,
                    modifier = iconModifier,
                    tint = contentColor
                )

                BibiUiMode.Miuix -> MiuixIcon(
                    imageVector = placeholder,
                    contentDescription = null,
                    modifier = iconModifier,
                    tint = contentColor
                )
            }
        }
    }
}
