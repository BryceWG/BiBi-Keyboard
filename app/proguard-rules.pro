# ==========================================
# 开源版 ProGuard 规则（main 源集）
# ==========================================

# 保留必要的兼容约束；release 由 R8 负责缩减、优化和混淆
-optimizations !code/simplification/arithmetic,!code/simplification/cast,!field/*
-optimizationpasses 3

# 精简日志
-assumenosideeffects class android.util.Log {
    public static *** v(...);
    public static *** d(...);
}

# 输出报告
-verbose
-printconfiguration build/outputs/proguard/configuration.txt
-printusage build/outputs/proguard/unused.txt

# 保留注解与源码信息
-keepattributes *Annotation*
-keepattributes Signature
-keepattributes InnerClasses
-keepattributes EnclosingMethod
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Parcelable
-keep class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# Serializable
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# ==========================================
# kotlinx.serialization
# ==========================================

-keepattributes InnerClasses
-dontnote kotlinx.serialization.**

-keep,includedescriptorclasses class com.brycewg.asrkb.**$$serializer { *; }
-keepclassmembers class com.brycewg.asrkb.** {
    *** Companion;
}
-keepclasseswithmembers class com.brycewg.asrkb.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# 序列化数据类（main 源集）
-keep class com.brycewg.asrkb.store.PromptPreset { *; }
-keep class com.brycewg.asrkb.store.SpeechPreset { *; }
-keep class com.brycewg.asrkb.store.AsrHistoryStore$* { *; }

# ==========================================
# 依赖库
# ==========================================

# Sherpa-ONNX JNI
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepnames class com.k2fsa.sherpa.onnx.**
-keepclasseswithmembernames class * {
    native <methods>;
}

# QuickJS JNI：所需 keep 已由 io.github.dokar3:quickjs-kt-android AAR 的
# consumer proguard.txt 提供（QuickJs、QuickJsException、MemoryUsage、
# binding.JsProperty/JsFunction/JsObject 与 kotlin.UByteArray），此处不重复。

# Lombok
-dontwarn lombok.**
-dontwarn org.projectlombok.**

# OkHttp & WebSocket
-dontwarn okhttp3.**
-dontwarn okio.**

# Ktor CIO 服务端 / WebSockets
-dontwarn io.ktor.**
-dontwarn org.slf4j.**
-keep class io.ktor.server.cio.CIOApplicationEngine { *; }
-keep class io.ktor.server.cio.CIOApplicationEngine$* { *; }
-keep class io.ktor.server.engine.ApplicationEngineFactory { *; }
-keep class io.ktor.server.engine.EmbeddedServer { *; }
-keep class io.ktor.server.websocket.WebSockets { *; }

# Kotlin 协程/元数据
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}
-keep class kotlin.Metadata { *; }
-keepclassmembers class ** {
    @kotlin.Metadata *;
}

# ==========================================
# 项目核心入口（main 源集）
# ==========================================

-keep class com.brycewg.asrkb.ime.AsrKeyboardService { *; }
-keep class com.brycewg.asrkb.ui.floating.FloatingAsrService { *; }

# BuildConfig
-keep class com.brycewg.asrkb.BuildConfig { *; }

# RootService 由独立 root 进程按类名构造。
-keep class com.brycewg.asrkb.ui.floating.RootKeepAliveService { public <init>(); }

# 保留前台翻译包下载入口，避免 R8 将其内联或横向合并进与开机链路共享的 lambda 触发静态误报。
-keep class com.brycewg.asrkb.ui.settings.compose.screens.TranslationDownloadClickHandler { *; }
-keepclassmembers class com.brycewg.asrkb.translation.TranslationDownloadService$Companion {
    public void start(android.app.Activity);
}

# 后台热词同步入口当前尚无直接调用点，保留入口与结果类型避免被 R8 整体裁剪。
-keep class com.brycewg.asrkb.asr.plugin.PluginHotwordSyncRunner { *; }
-keep class com.brycewg.asrkb.asr.plugin.PluginHotwordSyncRunner$* { *; }
-keep class com.brycewg.asrkb.asr.plugin.PluginHotwordSyncOutcome { *; }
-keep class com.brycewg.asrkb.asr.plugin.PluginHotwordSyncOutcome$* { *; }
-keep class com.brycewg.asrkb.asr.plugin.HotwordSyncScope { *; }
