/**
 * Pure source helpers for the ASR plugin editor: templates, clone rewriting, id allocation, and
 * line lookup for validation diagnostics.
 *
 * 归属模块：ui/settings/compose/screens
 */
package com.brycewg.asrkb.ui.settings.compose.screens

import com.brycewg.asrkb.asr.provider.ProviderId

private const val MAX_PROVIDER_ID_LENGTH = 64
private const val TEMPLATE_ID_PLACEHOLDER = "__PLUGIN_ID__"

internal fun batchPluginTemplate(providerId: String): String = BATCH_PLUGIN_TEMPLATE
    .replace(TEMPLATE_ID_PLACEHOLDER, providerId)

internal fun streamingPluginTemplate(providerId: String): String = STREAMING_PLUGIN_TEMPLATE
    .replace(TEMPLATE_ID_PLACEHOLDER, providerId)

/**
 * Rewrites the manifest id to [newId] and clears `legacyIds` for a cloned user plugin.
 * Returns null when the manifest object or its literal id cannot be located safely.
 */
internal fun clonePluginSource(source: String, oldId: String, newId: String): String? {
    val manifest = findManifestObject(source) ?: return null
    val idProperty = manifest.properties.firstOrNull { it.key == "id" } ?: return null
    val idLiteral = parseStringLiteral(source, idProperty.valueStart) ?: return null
    if (idLiteral.content != oldId) return null
    val replacements = ArrayList<SourceReplacement>(2)
    manifest.properties.firstOrNull { it.key == "legacyIds" }?.let { legacyProperty ->
        replacements += SourceReplacement(
            start = legacyProperty.valueStart,
            end = legacyProperty.valueEnd,
            text = "[]"
        )
    }
    replacements += SourceReplacement(
        start = idLiteral.contentStart,
        end = idLiteral.contentEnd,
        text = newId
    )
    var rewritten = source
    replacements.sortedByDescending { it.start }.forEach { replacement ->
        rewritten = rewritten.replaceRange(replacement.start, replacement.end, replacement.text)
    }
    return rewritten
}

internal fun allocateUniqueTemplateId(
    baseId: String,
    isUnavailable: (String) -> Boolean
): String {
    var candidate = truncateProviderId(baseId, "")
    if (!isUnavailable(candidate)) return candidate
    var counter = 2
    while (true) {
        val suffix = "_$counter"
        candidate = truncateProviderId(baseId, suffix)
        if (!isUnavailable(candidate)) return candidate
        counter += 1
    }
}

internal fun allocateCloneProviderId(
    sourceId: String,
    isUnavailable: (String) -> Boolean
): String {
    var suffix = "_custom"
    var counter = 2
    while (true) {
        val candidate = truncateProviderId(sourceId, suffix)
        if (!isUnavailable(candidate)) return candidate
        suffix = "_custom_$counter"
        counter += 1
    }
}

private fun truncateProviderId(baseId: String, suffix: String): String {
    val stemLength = (MAX_PROVIDER_ID_LENGTH - suffix.length).coerceAtLeast(1)
    val stem = baseId.take(stemLength)
    val candidate = stem + suffix
    if (ProviderId.ID_REGEX.matches(candidate)) return candidate
    val fallback = "plugin$suffix".take(MAX_PROVIDER_ID_LENGTH)
    return if (ProviderId.ID_REGEX.matches(fallback)) fallback else "plugin"
}

/**
 * Resolves the best-effort source line for a manifest field path such as
 * `manifest.configSchema[0].key` or `manifest.capabilities`.
 */
internal fun findManifestFieldLineNumber(source: String, fieldPath: String?): Int? {
    if (fieldPath.isNullOrBlank()) return null
    val manifest = findManifestObject(source) ?: return null
    val segments = fieldPath
        .split('.', '[', ']')
        .filter { segment -> segment.isNotBlank() && !segment.all(Char::isDigit) }
    if (segments.isEmpty()) return null
    if (segments.first() == "manifest") {
        if (segments.size == 1) return lineAtOffset(source, manifest.tokenStart)
        val topLevelKey = segments[1]
        val property = manifest.properties.firstOrNull { it.key == topLevelKey } ?: return null
        return lineAtOffset(source, property.keyStart)
    }
    val property = manifest.properties.firstOrNull { it.key == segments.last() } ?: return null
    return lineAtOffset(source, property.keyStart)
}

internal fun findManifestIdLineNumber(source: String): Int? {
    val manifest = findManifestObject(source) ?: return null
    val idProperty = manifest.properties.firstOrNull { it.key == "id" } ?: return null
    return lineAtOffset(source, idProperty.keyStart)
}

internal fun sourceLineStartOffset(source: String, lineNumber: Int): Int? {
    if (lineNumber <= 0) return null
    if (lineNumber == 1) return 0
    var currentLine = 1
    var index = 0
    while (index < source.length) {
        if (source[index] == '\n') {
            currentLine += 1
            if (currentLine == lineNumber) return index + 1
        }
        index += 1
    }
    return source.length
}

internal fun sourceLineRange(source: String, lineNumber: Int): IntRange? {
    val start = sourceLineStartOffset(source, lineNumber) ?: return null
    if (start >= source.length) return null
    var end = source.indexOf('\n', start)
    if (end < 0) end = source.length
    if (end > start && source[end - 1] == '\r') end -= 1
    return if (end > start) start until end else null
}

private fun lineAtOffset(source: String, offset: Int): Int {
    var line = 1
    val end = offset.coerceIn(0, source.length)
    var index = 0
    while (index < end) {
        if (source[index] == '\n') line += 1
        index += 1
    }
    return line
}

private data class SourceReplacement(
    val start: Int,
    val end: Int,
    val text: String
)

private data class ParsedStringLiteral(
    val content: String,
    val contentStart: Int,
    val contentEnd: Int,
    val end: Int
)

private data class ManifestProperty(
    val key: String,
    val keyStart: Int,
    val valueStart: Int,
    val valueEnd: Int
)

private data class ManifestObject(
    val tokenStart: Int,
    val openBrace: Int,
    val properties: List<ManifestProperty>
)

private fun findManifestObject(source: String): ManifestObject? {
    var index = 0
    while (index < source.length) {
        index = skipTrivia(source, index)
        if (index >= source.length) return null
        val ch = source[index]
        when {
            ch == '"' || ch == '\'' -> index = skipQuoted(source, index, ch)
            ch == '`' -> index = skipTemplate(source, index)
            ch == '/' && index + 1 < source.length && source[index + 1] == '/' ->
                index = skipLineComment(source, index)

            ch == '/' && index + 1 < source.length && source[index + 1] == '*' ->
                index = skipBlockComment(source, index)

            isIdentifierStart(ch) -> {
                val tokenStart = index
                val tokenEnd = readIdentifierEnd(source, index)
                if (source.substring(tokenStart, tokenEnd) == "manifest") {
                    var cursor = skipTrivia(source, tokenEnd)
                    if (cursor < source.length && (source[cursor] == ':' || source[cursor] == '=')) {
                        cursor = skipTrivia(source, cursor + 1)
                        if (cursor < source.length && source[cursor] == '{') {
                            val properties = parseManifestProperties(source, cursor)
                            if (properties != null) {
                                return ManifestObject(
                                    tokenStart = tokenStart,
                                    openBrace = cursor,
                                    properties = properties
                                )
                            }
                        }
                    }
                }
                index = tokenEnd
            }

            else -> index += 1
        }
    }
    return null
}

private fun parseManifestProperties(source: String, openBrace: Int): List<ManifestProperty>? {
    var index = openBrace + 1
    val properties = ArrayList<ManifestProperty>()
    while (true) {
        index = skipTrivia(source, index)
        if (index >= source.length) return null
        if (source[index] == '}') return properties
        val keyStart = index
        val key: String
        if (source[index] == '"' || source[index] == '\'') {
            val literal = parseStringLiteral(source, index) ?: return null
            key = literal.content
            index = literal.end
        } else if (isIdentifierStart(source[index])) {
            val end = readIdentifierEnd(source, index)
            key = source.substring(index, end)
            index = end
        } else {
            return null
        }
        index = skipTrivia(source, index)
        if (index >= source.length || source[index] != ':') return null
        index = skipTrivia(source, index + 1)
        val valueStart = index
        var depth = 0
        var cursor = index
        var valueEnd = -1
        while (cursor < source.length) {
            val ch = source[cursor]
            when {
                ch == '"' || ch == '\'' -> cursor = skipQuoted(source, cursor, ch)
                ch == '`' -> cursor = skipTemplate(source, cursor)
                ch == '/' && cursor + 1 < source.length && source[cursor + 1] == '/' ->
                    cursor = skipLineComment(source, cursor)

                ch == '/' && cursor + 1 < source.length && source[cursor + 1] == '*' ->
                    cursor = skipBlockComment(source, cursor)

                ch == '{' || ch == '[' || ch == '(' -> {
                    depth += 1
                    cursor += 1
                }

                ch == '}' && depth == 0 -> {
                    valueEnd = cursor
                    break
                }

                ch == ',' && depth == 0 -> {
                    valueEnd = cursor
                    break
                }

                ch == '}' || ch == ']' || ch == ')' -> {
                    depth = (depth - 1).coerceAtLeast(0)
                    cursor += 1
                }

                else -> cursor += 1
            }
        }
        if (valueEnd < 0) return null
        properties += ManifestProperty(
            key = key,
            keyStart = keyStart,
            valueStart = valueStart,
            valueEnd = valueEnd
        )
        index = if (source[valueEnd] == ',') valueEnd + 1 else valueEnd
    }
}

private fun parseStringLiteral(source: String, start: Int): ParsedStringLiteral? {
    if (start >= source.length) return null
    val quote = source[start]
    if (quote != '"' && quote != '\'') return null
    val contentStart = start + 1
    var index = contentStart
    while (index < source.length) {
        val ch = source[index]
        if (ch == '\\') {
            index += 2
            continue
        }
        if (ch == quote) {
            return ParsedStringLiteral(
                content = source.substring(contentStart, index),
                contentStart = contentStart,
                contentEnd = index,
                end = index + 1
            )
        }
        if (ch == '\n' || ch == '\r') return null
        index += 1
    }
    return null
}

private fun skipTrivia(source: String, start: Int): Int {
    var index = start
    while (index < source.length) {
        val ch = source[index]
        if (ch.isWhitespace()) {
            index += 1
        } else if (ch == '/' && index + 1 < source.length && source[index + 1] == '/') {
            index = skipLineComment(source, index)
        } else if (ch == '/' && index + 1 < source.length && source[index + 1] == '*') {
            index = skipBlockComment(source, index)
        } else {
            break
        }
    }
    return index
}

private fun skipQuoted(source: String, start: Int, quote: Char): Int {
    var index = start + 1
    while (index < source.length) {
        val ch = source[index]
        if (ch == '\\') {
            index += 2
            continue
        }
        if (ch == quote) return index + 1
        index += 1
    }
    return source.length
}

private fun skipTemplate(source: String, start: Int): Int {
    var index = start + 1
    while (index < source.length) {
        val ch = source[index]
        when {
            ch == '\\' -> index += 2
            ch == '`' -> return index + 1
            ch == '$' && index + 1 < source.length && source[index + 1] == '{' ->
                index = skipTemplateExpression(source, index + 2)

            else -> index += 1
        }
    }
    return source.length
}

private fun skipTemplateExpression(source: String, start: Int): Int {
    var index = start
    var depth = 1
    while (index < source.length && depth > 0) {
        val ch = source[index]
        when {
            ch == '"' || ch == '\'' -> index = skipQuoted(source, index, ch)
            ch == '`' -> index = skipTemplate(source, index)
            ch == '/' && index + 1 < source.length && source[index + 1] == '/' ->
                index = skipLineComment(source, index)

            ch == '/' && index + 1 < source.length && source[index + 1] == '*' ->
                index = skipBlockComment(source, index)

            ch == '{' -> {
                depth += 1
                index += 1
            }

            ch == '}' -> {
                depth -= 1
                index += 1
            }

            else -> index += 1
        }
    }
    return index
}

private fun skipLineComment(source: String, start: Int): Int {
    val newline = source.indexOf('\n', start)
    return if (newline < 0) source.length else newline + 1
}

private fun skipBlockComment(source: String, start: Int): Int {
    val end = source.indexOf("*/", start + 2)
    return if (end < 0) source.length else end + 2
}

private fun isIdentifierStart(ch: Char): Boolean = ch == '_' || ch == '$' || ch in 'a'..'z' || ch in 'A'..'Z'

private fun readIdentifierEnd(source: String, start: Int): Int {
    var index = start
    while (index < source.length) {
        val ch = source[index]
        if (!isIdentifierStart(ch) && ch !in '0'..'9') break
        index += 1
    }
    return index
}

private val BATCH_PLUGIN_TEMPLATE = """
/**
 * Custom batch ASR plugin template.
 * Update manifest.id when you want to create another separate plugin.
 */
export default {
  manifest: {
    id: "__PLUGIN_ID__",
    name: { default: "Custom Batch Plugin" },
    version: "1.0.0",
    minApiVersion: 1,
    tags: ["online", "non_streaming", "custom"],
    capabilities: ["batch", "backup_candidate"],
    allowedDomains: ["api.openai.com"],
    allowUserConfiguredEndpointHost: true,
    batchAudioFormat: "wav_16k_mono",
    configSchema: [
      {
        key: "endpoint",
        type: "text",
        role: "endpoint",
        required: true,
        label: { default: "Endpoint" },
        defaultValue: "https://api.openai.com/v1/audio/transcriptions"
      },
      {
        key: "apiKey",
        type: "secret",
        role: "credential",
        label: { default: "API Key" }
      },
      {
        key: "model",
        type: "select",
        role: "model",
        required: true,
        label: { default: "Model" },
        defaultValue: "gpt-4o-mini-transcribe",
        allowCustom: true,
        options: [
          { value: "gpt-4o-mini-transcribe", label: "gpt-4o-mini-transcribe" },
          { value: "whisper-1", label: "whisper-1" }
        ]
      }
    ]
  },

  async recognize(audio, ctx) {
    const endpoint = String(ctx.config.endpoint || "").trim();
    const apiKey = String(ctx.config.apiKey || "").trim();
    const model = String(ctx.config.model || "whisper-1").trim();
    const headers = {};
    if (apiKey) headers.Authorization = "Bearer " + apiKey;

    const resp = await host.http.request({
      url: endpoint,
      method: "POST",
      headers,
      multipart: [
        { name: "file", audioHandle: audio },
        { name: "model", value: model }
      ],
      logModel: model
    });

    if (!resp.ok) {
      return {
        error: {
          code: resp.status,
          message: "HTTP " + resp.status + ": " + resp.text.slice(0, 200)
        }
      };
    }
    const data = resp.json();
    if (!data) {
      return { error: { code: "invalid_response", message: "Response is not valid JSON" } };
    }
    return { text: String(data.text || "").trim() };
  }
};
""".trimIndent()

private val STREAMING_PLUGIN_TEMPLATE = """
/**
 * Custom streaming ASR plugin template.
 * Update manifest.id and allowedDomains for your streaming service.
 */
export default {
  manifest: {
    id: "__PLUGIN_ID__",
    name: { default: "Custom Streaming Plugin" },
    version: "1.0.0",
    minApiVersion: 1,
    tags: ["online", "streaming", "custom"],
    capabilities: ["streaming"],
    allowedDomains: ["api.example.com"],
    allowUserConfiguredEndpointHost: true,
    streamSampleRate: 16000,
    streamFrameMs: 100,
    configSchema: [
      {
        key: "endpoint",
        type: "text",
        role: "endpoint",
        required: true,
        label: { default: "Endpoint" },
        defaultValue: "wss://api.example.com/v1/stream"
      },
      {
        key: "apiKey",
        type: "secret",
        role: "credential",
        label: { default: "API Key" }
      },
      {
        key: "model",
        type: "text",
        role: "model",
        label: { default: "Model" },
        defaultValue: "default"
      }
    ]
  },

  createStreamSession(ctx, emitter) {
    let ws = null;
    let finishResolve = null;

    return {
      async start() {
        ws = await host.ws.connect({
          url: String(ctx.config.endpoint || ""),
          headers: ctx.config.apiKey
            ? { Authorization: "Bearer " + String(ctx.config.apiKey) }
            : {},
          audioTransport: { type: "raw_binary" },
          logModel: String(ctx.config.model || ""),
          onTextMessage(text) {
            let message = null;
            try {
              message = JSON.parse(text);
            } catch (e) {
              return;
            }
            if (message.type === "partial") {
              emitter.emitPartial(String(message.text || ""));
            } else if (message.type === "final") {
              ws.noteResponse("type=final");
              emitter.emitFinal(String(message.text || ""));
              if (finishResolve) finishResolve();
            } else if (message.type === "error") {
              ws.noteResponse("type=error");
              emitter.emitError(String(message.message || "stream_error"), message.code);
              if (finishResolve) finishResolve();
            }
          },
          onError(error) {
            emitter.emitError(String((error && error.message) || error || "stream_error"));
            if (finishResolve) finishResolve();
          }
        });
        ws.sendText(JSON.stringify({
          type: "config",
          model: String(ctx.config.model || ""),
          language: ctx.language || "auto"
        }));
      },

      async finish() {
        if (!ws) return;
        ws.sendText(JSON.stringify({ type: "eof" }));
        await new Promise((resolve) => {
          finishResolve = resolve;
        });
        ws.close(1000, "done");
      },

      cancel() {
        if (ws) ws.close(1000, "canceled");
        if (finishResolve) finishResolve();
      }
    };
  }
};
""".trimIndent()
