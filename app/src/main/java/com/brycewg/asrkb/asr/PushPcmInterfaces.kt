package com.brycewg.asrkb.asr

/**
 * 外部（小企鹅）推送 PCM 音频的消费接口。
 *
 * 约定：
 * - 采样率固定 16000；声道固定 1；编码 PCM16LE。
 * - 引擎内部可做基本校验，不匹配可忽略该帧并记录日志。
 */
interface ExternalPcmConsumer {
    fun appendPcm(pcm: ByteArray, sampleRate: Int, channels: Int)

    suspend fun awaitReady(timeoutMs: Long = LOCAL_MODEL_READY_WAIT_MAX_MS): Boolean = true
}

/**
 * 可取消的 ASR 引擎。
 *
 * 用于页面销毁、用户清理等场景，仅释放资源，不把已缓存的 PCM 当成完整录音提交识别。
 */
interface CancelableAsrEngine {
    fun cancel()
}

internal fun StreamingAsrEngine.cancelSession() {
    if (this is CancelableAsrEngine) cancel() else stop()
}

/**
 * 统一的“批量 PCM 识别”接口。
 *
 * 适用于各供应商的非流式（文件）引擎：
 * - 现有 File 引擎只需实现该接口，并在实现中直接调用其自身的 protected recognize(pcm)。
 * - 便于通用的 Push-PCM 适配器在 stop() 时一次性提交聚合的 PCM。
 */
interface PcmBatchRecognizer {
    suspend fun recognizeFromPcm(pcm: ByteArray)
}

/** 暴露渐进分段重试的待处理计数，供停录后的处理超时计算加余量。 */
interface ProgressiveRetryStatusOwner {
    fun peekPendingRetryCount(): Int
}

internal interface VadPcmConsumer {
    val needsVadProbabilities: Boolean

    fun appendPcm(pcm: ByteArray, sampleRate: Int, channels: Int, probabilities: VadProbabilities)
}

internal fun ExternalPcmConsumer.appendPcmWithVad(
    pcm: ByteArray,
    sampleRate: Int,
    channels: Int,
    probabilities: VadProbabilities?
) {
    if (probabilities != null && this is VadPcmConsumer) {
        appendPcm(pcm, sampleRate, channels, probabilities)
    } else {
        appendPcm(pcm, sampleRate, channels)
    }
}

/** 主备外层已经决定整轮是否跳过；子引擎只做裁剪，不再逐段判空。 */
internal interface SessionEmptyAudioConsumer {
    var emptyAudioHandledBySession: Boolean
}
