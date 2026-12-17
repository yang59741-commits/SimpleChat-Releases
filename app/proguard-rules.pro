# --- kotlinx.serialization ---
# kotlinx-serialization-core-jvm:1.11.0 已内置适配 R8 Full Mode 的 kotlinx-serialization-common.pro
# 与 kotlinx-serialization-r8.pro（覆盖 @Serializable Companion / INSTANCE / serializer() /
# $$serializer descriptor / sealed 多态运行期注解与枚举），无需再手写通配规则锁死全应用 Companion。

# --- OkHttp ---
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ChatScreen 的 Compose 入口包含多组变更掩码。R8 合并类并改写其签名后，
# Android 16 在冷启动时将回调寄存器误作 int 并抛出 VerifyError。
-keep,allowobfuscation class com.simplechat.app.ui.chat.ChatScreenKt {
    public static void ChatScreen(...);
}

# --- Room ---
-keep class * extends androidx.room.RoomDatabase { <init>(); }

# --- ONNX Runtime (端侧 SenseVoice 离线识别) ---
# 保留所有可达类上的 native 方法及其签名关联类型，允许未使用的 Training / CUDA / TensorRT 等类被裁剪
-keepclasseswithmembernames,includedescriptorclasses class ai.onnxruntime.** {
    native <methods>;
}
# 精确保留 libonnxruntime4j_jni.so 通过 FindClass / NewObject 直接引用或构造的类型与构造器
-keep,includedescriptorclasses class ai.onnxruntime.OrtException {
    <init>(int, java.lang.String);
}
-keep,includedescriptorclasses class ai.onnxruntime.OnnxModelMetadata {
    <init>(java.lang.String, java.lang.String, java.lang.String, java.lang.String, java.lang.String, long, java.lang.String[]);
}
-keep,includedescriptorclasses class ai.onnxruntime.NodeInfo {
    <init>(java.lang.String, ai.onnxruntime.ValueInfo);
}
-keep,includedescriptorclasses class ai.onnxruntime.TensorInfo {
    <init>(long[], java.lang.String[], int);
}
-keep,includedescriptorclasses class ai.onnxruntime.OnnxTensor {
    <init>(long, long, ai.onnxruntime.TensorInfo);
}
-keep,includedescriptorclasses class ai.onnxruntime.MapInfo {
    <init>(int, int, int);
}
-keep,includedescriptorclasses class ai.onnxruntime.SequenceInfo {
    <init>(int, int);
    <init>(int, ai.onnxruntime.MapInfo);
}
-keep,includedescriptorclasses class ai.onnxruntime.OnnxMap {
    <init>(long, long, ai.onnxruntime.MapInfo);
}
-keep,includedescriptorclasses class ai.onnxruntime.OnnxSequence {
    <init>(long, long, ai.onnxruntime.SequenceInfo);
}
-keep,includedescriptorclasses class ai.onnxruntime.OnnxSparseTensor {
    <init>(long, long, int, ai.onnxruntime.TensorInfo);
}
-keep interface ai.onnxruntime.OnnxValue
-keep interface ai.onnxruntime.ValueInfo
-dontwarn ai.onnxruntime.**

# --- Release 裁剪调试日志（保留 w / e 以便排障） ---
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
