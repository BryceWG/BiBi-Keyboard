// Shared listener interface for local model load progress presented by ASR entry points.
package com.brycewg.asrkb.asr

interface LocalModelLoadUi {
    fun onLocalModelLoadStart()
    fun onLocalModelLoadDone()
}
