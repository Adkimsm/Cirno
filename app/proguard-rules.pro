# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile
# Hook 侧、配置模型、Binder 契约与共享工具（仅占 APK 类数 ~8%）：
# 完整保留，确保：
# 1. system_server / SystemUI 日志与崩溃堆栈原生可读（无需匹配具体版本的 mapping.txt）
# 2. 未来 hook 侧、配置 schema、AIDL、内部反射的迭代零 ProGuard 风险
# UI 侧（io.github.adkimsm.cirno.ui.**，占 APK 体积 ~92%）全面交由 R8 裁剪、内联与混淆。
-keep class !io.github.adkimsm.cirno.ui.**,io.github.adkimsm.cirno.** { *; }

# --- UI 侧结构化保活规则（自动覆盖未来新增同类组件）---

# libsu RootService（在独立 app_process 中按类名实例化）
-keep class * extends com.topjohnwu.superuser.ipc.RootService { *; }

# ViewModelProvider 反射构造
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    public <init>(...);
}

# UI 侧现有及未来新增的 AIDL 接口、Stub、Proxy
-keep interface io.github.adkimsm.cirno.ui.** extends android.os.IInterface { *; }
-keep class io.github.adkimsm.cirno.ui.** implements android.os.IInterface { *; }

# UI 侧 Gson 序列化 / 反序列化模型（若未来在 ui/ 新增 Gson DTO，请标注 @SerializedName 或 @Keep）
-keepattributes Signature,InnerClasses,EnclosingMethod
-keep class io.github.adkimsm.cirno.ui.core.utils.RunningProcessItem {
    <fields>;
    <init>(...);
}
-keep class io.github.adkimsm.cirno.ui.core.utils.RunningProcessSnapshot {
    <fields>;
    <init>(...);
}
-keep class io.github.adkimsm.cirno.ui.core.utils.RunningTargetInfo {
    <fields>;
    <init>(...);
}
-keep class io.github.adkimsm.cirno.ui.core.utils.LogExportZipUtils$* {
    <fields>;
}
-keep @androidx.annotation.Keep class io.github.adkimsm.cirno.ui.** { *; }
-keepclassmembers class io.github.adkimsm.cirno.ui.** {
    @androidx.annotation.Keep *;
    @com.google.gson.annotations.SerializedName <fields>;
}
