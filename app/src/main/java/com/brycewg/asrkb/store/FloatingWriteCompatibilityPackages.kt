/**
 * 悬浮球兼容写入的包名匹配及旧名单合并。
 */
package com.brycewg.asrkb.store

internal val DEFAULT_FLOATING_WRITE_COMPATIBILITY_PACKAGES = """
    com.tencent.mm
    org.telegram.messenger
    org.telegram.messenger.web
    nu.gpu.nagram
    xyz.nextalone.nagram
    tw.nekomimi.nekogram
    com.radolyn.ayugram
    md.obsidian
    notion.id
    org.b3log.siyuan
    com.logseq.app
    net.cozic.joplin
    com.yuque.mobile.android.app
    com.evernote
    com.yinxiang
    com.youdao.note
    com.google.android.apps.docs.editors.docs
    com.google.android.apps.docs.editors.sheets
    com.google.android.apps.docs.editors.slides
    com.google.android.keep
    com.google.android.apps.photos
    com.google.android.gm
    com.microsoft.office.word
    com.microsoft.office.onenote
    com.microsoft.office.officehubrow
    cn.wps.moffice_eng
    cn.wps.moffice_i18n
    com.tencent.docs
    com.tencent.androidqqmail
    com.ss.android.lark
    com.larksuite.suite
    com.termux
    com.server.auditor.ssh.client
    com.fastmail.app
    bin.mt.plus
""".trimIndent()

internal fun floatingWritePackageNames(value: String): Set<String> = value.lineSequence()
    .map { it.trim() }
    .filter { it.isNotEmpty() && !it.equals("all", ignoreCase = true) && '*' !in it }
    .toSet()

internal fun mergeLegacyFloatingWritePackages(compatibility: String?, paste: String?): String = (
    floatingWritePackageNames(DEFAULT_FLOATING_WRITE_COMPATIBILITY_PACKAGES) +
        floatingWritePackageNames(compatibility.orEmpty()) +
        floatingWritePackageNames(paste.orEmpty())
    ).joinToString("\n")
