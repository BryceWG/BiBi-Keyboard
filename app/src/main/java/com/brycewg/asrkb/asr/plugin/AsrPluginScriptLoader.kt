// Shared single-file ASR plugin module loading contract for manifests and execution.
package com.brycewg.asrkb.asr.plugin

import com.dokar.quickjs.ModuleContent
import com.dokar.quickjs.ModuleImportType
import com.dokar.quickjs.ModuleLoader

internal const val ASR_PLUGIN_ENTRY_MODULE_NAME = "bibi_asr_plugin_entry.js"
internal const val ASR_PLUGIN_LOAD_FILENAME = "plugin_script_bootstrap.js"

/**
 * Single-file module contract shared by manifest validation and runtime execution.
 *
 * Only the entry source is exposed as a JavaScript module; every other static or dynamic import
 * fails. CommonJS callers get a fresh `module`/`exports` pair, while ES module callers use
 * `export default`. Both paths resolve to the same exported plugin object.
 */
internal val ASR_PLUGIN_EXPORT_LOAD_SNIPPET: String = """
    globalThis.module = { exports: {} };
    globalThis.exports = globalThis.module.exports;
    const __bibiNamespace = await import("$ASR_PLUGIN_ENTRY_MODULE_NAME");
    const __bibiHasDefault = "default" in __bibiNamespace;
    const __bibiExported = __bibiHasDefault ? __bibiNamespace.default : globalThis.module.exports;
""".trimIndent()

internal fun asrPluginModuleLoader(scriptSource: String): ModuleLoader = ModuleLoader { name, type ->
    if (type == ModuleImportType.Js && name == ASR_PLUGIN_ENTRY_MODULE_NAME) {
        ModuleContent.Source(scriptSource)
    } else {
        null
    }
}
