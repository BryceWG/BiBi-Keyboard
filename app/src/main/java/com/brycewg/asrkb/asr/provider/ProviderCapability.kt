// Capability flags used by the host to route and expose ASR providers.
package com.brycewg.asrkb.asr.provider

internal enum class ProviderCapability {
    BATCH,
    STREAMING,
    PSEUDO_STREAMING,
    LOCAL,
    BACKUP_CANDIDATE,
    HOTWORDS,
    PRECOMPILED_HOTWORDS,
    CONTEXT_PROMPT,
    LANGUAGE_HINT,
    VOICE_EDIT_NATIVE,
    MULTI_PROFILE,
    CUSTOM_ENDPOINT
}
