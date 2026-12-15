# R8 规则：只保留反射 / 序列化真正需要的入口，其余交给默认优化。

# 崩溃堆栈保留行号，但隐藏原始文件名（发布包不暴露源码路径）。
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# kotlinx.serialization：@Serializable 类的 Companion / serializer() 由 R8 反射查找。
-keepattributes *Annotation*, InnerClasses, Signature, RuntimeVisibleAnnotations, AnnotationDefault
-dontnote kotlinx.serialization.**
-keep,includedescriptorclasses class **$$serializer { *; }
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class ** {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp 的可选 TLS 实现（Conscrypt / BouncyCastle / OpenJSSE）不打包，忽略对应告警。
-dontwarn okhttp3.internal.platform.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# snakeyaml-engine 通过 ServiceLoader 发现实现，保留元数据。
-keepnames class org.snakeyaml.engine.** { *; }

# McpStdioTransport 是桌面端实现，随 core-mcp 一起进入 APK；ProcessHandle 是 Java 9 API，
# Android 上没有。它只在桌面/网页端 close() 里被调用，Android 侧不会走到，忽略链接告警。
-dontwarn java.lang.ProcessHandle
