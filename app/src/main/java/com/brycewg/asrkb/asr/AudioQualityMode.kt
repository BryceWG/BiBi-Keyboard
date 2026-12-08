// User-selected audio preprocessing mode.
package com.brycewg.asrkb.asr

enum class AudioQualityMode(val id: String) {
    SpeakerExtraction("speaker_extraction"),
    Off("off");

    companion object {
        fun fromId(id: String?): AudioQualityMode? = entries.find { it.id == id }
    }
}
