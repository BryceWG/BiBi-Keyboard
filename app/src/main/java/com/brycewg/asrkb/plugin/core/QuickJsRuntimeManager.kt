// 管理插件沙箱 QuickJS session 的按需创建、串行求值与资源释放。
package com.brycewg.asrkb.plugin.core

import android.util.Log
import com.dokar.quickjs.ModuleLoader
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.evaluate as evaluateWithType
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.reflect.KType
import kotlin.reflect.typeOf
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "QuickJsRuntimeManager"
private const val DEFAULT_EVALUATION_TIMEOUT_MILLIS = 500L
private const val MAX_EVALUATION_TIMEOUT_MILLIS = 500L
private const val DEFAULT_MEMORY_LIMIT_BYTES = 64L * 1024L * 1024L

/**
 * 插件 QuickJS 运行时入口。
 *
 * 每次 [borrow] / [withSession] 都按需创建全新的原生 QuickJS context 与独占单线程
 * Dispatcher，session 结束即关闭，不跨会话复用任何 JS 状态。
 *
 * 构造参数 [configureSandbox] 是可信 Kotlin 宿主绑定的注入接缝：仅在新建该 session 的
 * context 时调用一次，绑定只属于本次 session；默认不注入任何 host 能力。该回调在
 * session 的独占 Dispatcher 上执行，可为 suspend 以便安装需要初始化 JS 包装层的 host。
 * [createModuleLoader] 同样按 session 调用：仅当需要 ES module 加载时由调用方提供，
 * loader 只能暴露本次会话可信的内存模块源码，默认禁用模块加载。
 */
internal class QuickJsRuntimeManager(
    private val evaluationTimeoutMillis: Long = DEFAULT_EVALUATION_TIMEOUT_MILLIS,
    private val memoryLimitBytes: Long = DEFAULT_MEMORY_LIMIT_BYTES,
    private val configureSandbox: suspend (QuickJs) -> Unit = {},
    private val createModuleLoader: (() -> ModuleLoader)? = null
) {
    init {
        require(evaluationTimeoutMillis in 1L..MAX_EVALUATION_TIMEOUT_MILLIS) {
            "evaluationTimeoutMillis must be in 1..$MAX_EVALUATION_TIMEOUT_MILLIS"
        }
        require(memoryLimitBytes > 0L) { "memoryLimitBytes must be > 0" }
    }

    private val nextSessionId = AtomicLong(0L)

    /**
     * 创建一次性 session，并在 block 正常结束、抛错或取消时关闭原生资源。
     */
    suspend fun <T> withSession(
        providerId: String,
        pluginVersion: String,
        block: suspend QuickJsSession.() -> T
    ): T {
        val session = borrow(providerId, pluginVersion)
        return try {
            session.block()
        } finally {
            session.close()
        }
    }

    /**
     * 显式借出 session，供后续流式等需要跨多次求值持有 context 的调用方使用。
     * 调用方必须在自身作用域结束时（含取消/错误路径）调用 [QuickJsSession.close]。
     *
     * [onCancel] 是 session 级最小取消接缝：在 [QuickJsSession.close] 等待在途求值退出之前
     * 同步调用，用于立即取消该 session 持有的网络请求/外部任务；回调必须非阻塞且幂等。
     */
    suspend fun borrow(
        providerId: String,
        pluginVersion: String,
        onCancel: (() -> Unit)? = null
    ): QuickJsSession {
        require(providerId.isNotBlank()) { "providerId must not be blank" }
        require(pluginVersion.isNotBlank()) { "pluginVersion must not be blank" }

        val sessionId = nextSessionId.incrementAndGet()
        val executor = QuickJsExecutor(sessionId, evaluationTimeoutMillis)
        val dispatcher = executor.asCoroutineDispatcher()
        var createdQuickJs: QuickJs? = null
        try {
            withContext(dispatcher) {
                val loaderFactory = createModuleLoader
                val quickJs = if (loaderFactory != null) {
                    QuickJs.create(dispatcher, loaderFactory())
                } else {
                    QuickJs.create(dispatcher)
                }
                createdQuickJs = quickJs
                quickJs.memoryLimit = memoryLimitBytes
                quickJs.evaluationTimeoutMillis = evaluationTimeoutMillis
                configureSandbox(quickJs)
                // QuickJS's own deadline includes the time suspended in host HTTP. After setup,
                // limit each active dispatcher turn so a slow response cannot interrupt JS.
                quickJs.evaluationTimeoutMillis = 0L
                executor.interruptEvaluation = quickJs::interruptEvaluation
            }
            val quickJs = checkNotNull(createdQuickJs) { "QuickJS creation did not complete" }
            return QuickJsSession(
                providerId = providerId,
                pluginVersion = pluginVersion,
                dispatcher = dispatcher,
                executor = executor,
                quickJs = quickJs,
                onCancel = onCancel
            )
        } catch (t: Throwable) {
            closeQuickJsAndResources(createdQuickJs, dispatcher, executor)
            throw t
        }
    }
}

/**
 * 单次识别或 manifest 会话独占的 QuickJS 环境。
 *
 * - 同一 session 的求值通过互斥锁串行执行。
 * - 经典脚本直接执行源码，不做包装；调用方负责按 CommonJS/模块契约传入代码。
 * - 任意求值出错、超时、取消，或显式 [close]，都会中断并关闭该 session 的
 *   QuickJS context、单线程 Dispatcher 与 executor；关闭可重复调用。
 */
internal class QuickJsSession internal constructor(
    val providerId: String,
    val pluginVersion: String,
    private val dispatcher: ExecutorCoroutineDispatcher,
    private val executor: ExecutorService,
    private val quickJs: QuickJs,
    private val onCancel: (() -> Unit)? = null
) {
    private val closed = AtomicBoolean(false)
    private val closeMutex = Mutex()
    private val operationMutex = Mutex()

    val isClosed: Boolean
        get() = closed.get()

    suspend inline fun <reified T> evaluate(
        code: String,
        filename: String = "main.js",
        asModule: Boolean = false
    ): T = evaluateTyped(code, typeOf<T>(), filename, asModule)

    @PublishedApi
    internal suspend fun <T> evaluateTyped(
        code: String,
        type: KType,
        filename: String,
        asModule: Boolean
    ): T = runOperation {
        evaluateWithType<T>(code, type, filename, asModule)
    }

    private suspend fun <T> runOperation(block: suspend QuickJs.() -> T): T {
        check(!closed.get()) { "QuickJsSession is closed" }
        return try {
            withContext(dispatcher) {
                operationMutex.withLock {
                    check(!closed.get()) { "QuickJsSession is closed" }
                    val js = quickJs
                    check(!js.isClosed) { "QuickJsSession is closed" }
                    js.block()
                }
            }
        } catch (t: Throwable) {
            close()
            throw t
        }
    }

    /**
     * 中断并释放本 session 的 QuickJS context 与执行器。
     *
     * 关闭动作在 NonCancellable 中完成，并切到 session 的 Dispatcher 上执行 native close，
     * 避免在调用方主线程同步等待正在运行的 JS。若仍有求值在执行，会先请求 native
     * interrupt，再等待其让出单会话互斥锁后关闭。
     */
    suspend fun close() {
        withContext(NonCancellable) {
            closeMutex.withLock {
                if (!closed.compareAndSet(false, true)) return@withLock
                try {
                    notifyCancel()
                    if (!quickJs.isClosed) {
                        try {
                            quickJs.interruptEvaluation()
                        } catch (t: Throwable) {
                            Log.w(TAG, "QuickJS interrupt during close failed", t)
                        }
                    }
                    operationMutex.withLock {
                        // Wait until any in-flight evaluation releases the session.
                    }
                } finally {
                    closeQuickJsAndResources(quickJs, dispatcher, executor)
                }
            }
        }
    }

    private fun notifyCancel() {
        val callback = onCancel ?: return
        try {
            callback()
        } catch (t: Throwable) {
            Log.w(TAG, "QuickJS session cancel callback failed", t)
        }
    }
}

private class QuickJsExecutor(
    sessionId: Long,
    private val evaluationTimeoutMillis: Long
) : ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue(), { runnable ->
    Thread(runnable, "bibi-quickjs-$sessionId").apply { isDaemon = true }
}) {
    @Volatile
    var interruptEvaluation: (() -> Unit)? = null

    private val watchdogLock = Any()
    private var turn = 0L
    private var alarm: ScheduledFuture<*>? = null

    override fun beforeExecute(thread: Thread, runnable: Runnable) {
        super.beforeExecute(thread, runnable)
        val interrupt = interruptEvaluation ?: return
        synchronized(watchdogLock) {
            val currentTurn = ++turn
            alarm = watchdog.schedule({
                synchronized(watchdogLock) {
                    if (turn == currentTurn && alarm != null) interrupt()
                }
            }, evaluationTimeoutMillis, TimeUnit.MILLISECONDS)
        }
    }

    override fun afterExecute(runnable: Runnable, error: Throwable?) {
        synchronized(watchdogLock) {
            alarm?.cancel(false)
            alarm = null
        }
        super.afterExecute(runnable, error)
    }

    companion object {
        private val watchdog = ScheduledThreadPoolExecutor(1) { runnable ->
            Thread(runnable, "bibi-quickjs-watchdog").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}

private suspend fun closeQuickJsAndResources(
    quickJs: QuickJs?,
    dispatcher: ExecutorCoroutineDispatcher,
    executor: ExecutorService
) {
    withContext(NonCancellable) {
        if (quickJs != null) {
            try {
                withContext(dispatcher) {
                    try {
                        if (!quickJs.isClosed) {
                            quickJs.close()
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "QuickJS native close failed", t)
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "QuickJS close dispatch failed", t)
                try {
                    if (!quickJs.isClosed) {
                        quickJs.close()
                    }
                } catch (closeError: Throwable) {
                    Log.w(TAG, "QuickJS native close failed", closeError)
                }
            }
        }
        try {
            dispatcher.close()
        } catch (t: Throwable) {
            Log.w(TAG, "QuickJS dispatcher close failed", t)
        }
        try {
            executor.shutdownNow()
        } catch (t: Throwable) {
            Log.w(TAG, "QuickJS executor shutdown failed", t)
        }
    }
}
