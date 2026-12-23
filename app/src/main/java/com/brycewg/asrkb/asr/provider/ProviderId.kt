// Stable provider identifier shared by the host registry, routing, and persisted references.
package com.brycewg.asrkb.asr.provider

@JvmInline
internal value class ProviderId(val value: String) {
    init {
        require(ID_REGEX.matches(value)) { "Invalid provider id: $value" }
    }

    override fun toString(): String = value

    companion object {
        // Lowercase letters, digits, underscore, hyphen, and dot (reverse-domain IDs are allowed).
        val ID_REGEX = Regex("^[a-z0-9][a-z0-9._-]{1,63}$")

        val SENSEVOICE = ProviderId("sensevoice")
        val FUNASR_NANO = ProviderId("funasr_nano")
        val QWEN3_ASR = ProviderId("qwen3_asr")
        val PARAKEET = ProviderId("parakeet")
        val GIGA_AM = ProviderId("giga_am")
        val FIRERED_ASR = ProviderId("firered_asr")
        val X_ASR = ProviderId("x_asr")

        val SILICONFLOW_FREE = ProviderId("siliconflow_free")
        val SILICONFLOW = ProviderId("siliconflow")

        val VOLC = ProviderId("volc")
        val ELEVENLABS = ProviderId("elevenlabs")
        val OPENAI = ProviderId("openai")
        val OPENROUTER = ProviderId("openrouter")
        val DASHSCOPE = ProviderId("dashscope")
        val GEMINI = ProviderId("gemini")
        val SONIOX = ProviderId("soniox")
        val STEP_AUDIO = ProviderId("stepaudio")
        val ZHIPU = ProviderId("zhipu")
        val COHERE = ProviderId("cohere")
        val MIMO = ProviderId("mimo")
        val TENCENT = ProviderId("tencent")
        val DEEPSEEK = ProviderId("deepseek")
    }
}
