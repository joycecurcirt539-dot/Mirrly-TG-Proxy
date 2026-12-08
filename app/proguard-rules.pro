# ====================================================================
# Mirrly TG Proxy - R8 & Proguard Optimization Rules
# ====================================================================

# --- Stacktraces & Debugging Attributes ---
-keepattributes Signature,InnerClasses,EnclosingMethod,AnnotationDefault,*Annotation*,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# --- OkHttp & Networking ---
-keepclassmembers class * {
    @okhttp3.internal.annotations.EverythingIsNonNull *;
}
-dontwarn okhttp3.internal.platform.**
-dontwarn org.codehaus.mojo.animal_sniffer.**

# --- JNA (Java Native Access) & Go/C Native Proxy ---
-keep interface com.sun.jna.** { *; }
-keep class com.sun.jna.** { *; }
-keep interface * extends com.sun.jna.Library { *; }
-keep class * implements com.sun.jna.Library { *; }
-keep interface * extends com.sun.jna.Callback { *; }
-keep class * implements com.sun.jna.Callback { *; }
-dontwarn com.sun.jna.**
-dontwarn java.awt.**
-keep interface com.mirrly.tgproxy.core.ProxyLibrary { *; }
-keep class com.mirrly.tgproxy.core.ProxyLibrary** { *; }
-keep interface com.mirrly.tgproxy.core.VpnLibrary { *; }
-keep class com.mirrly.tgproxy.core.VpnLibrary** { *; }
-keep interface com.mirrly.tgproxy.core.ProtectCallback { *; }
-keep class com.mirrly.tgproxy.core.ProtectCallback** { *; }
-keep class com.mirrly.tgproxy.core.NativeProxy { *; }
-keep class com.mirrly.tgproxy.core.NativeProxy** { *; }

# --- JNI & Native Security Library (mirrly_sec) ---
-keep class com.mirrly.tgproxy.util.SignatureVerifier { *; }
-keep class com.mirrly.tgproxy.util.SignatureStatus { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# --- WorkManager Background Workers ---
-keep class * extends androidx.work.ListenableWorker {
    public <init>(...);
}

# --- Enums (SessionStatus, ProxyMode, etc.) ---
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# --- Jetpack Compose ---
-keepclassmembers class * {
    @androidx.compose.runtime.Composable *;
}

# --- Compose UI sealed/data classes referenced by R8 ---
-keep class com.mirrly.tgproxy.ui.MarkdownBlock { *; }
-keep class com.mirrly.tgproxy.ui.MarkdownBlock* { *; }
-keep class com.mirrly.tgproxy.ui.ProxyUiState { *; }
-keep class com.mirrly.tgproxy.ui.TechSpecItem { *; }
-keep class com.mirrly.tgproxy.ui.WallpaperImage { *; }
-keep class com.mirrly.tgproxy.util.ContextExtensionsKt { *; }
-dontwarn com.mirrly.tgproxy.ui.MarkdownBlock
-dontwarn com.mirrly.tgproxy.ui.MarkdownBlock*
-dontwarn com.mirrly.tgproxy.ui.ProxyUiState
-dontwarn com.mirrly.tgproxy.ui.TechSpecItem
-dontwarn com.mirrly.tgproxy.ui.WallpaperImage
-dontwarn com.mirrly.tgproxy.util.ContextExtensionsKt

# --- R8 fullMode: Kotlin top-level и Compose-generated классы ---
# AGP 8.x включает R8 fullMode по умолчанию, что удаляет Kotlin *Kt top-level классы
# и ComposableSingletons$*Kt compose-generated синглтоны. Сохраняем весь пакет UI.
-keep class com.mirrly.tgproxy.ui.** { *; }
-keep class com.mirrly.tgproxy.util.** { *; }
-keep class com.mirrly.tgproxy.service.** { *; }
-keep class com.mirrly.tgproxy.service.masque.** { *; }
-keep interface com.mirrly.tgproxy.service.masque.** { *; }
-keepclasseswithmembernames class com.mirrly.tgproxy.service.masque.** {
    native <methods>;
}
-keepclassmembers class com.mirrly.tgproxy.** {
    public *;
    protected *;
}
-dontwarn com.mirrly.tgproxy.ui.**
-dontwarn com.mirrly.tgproxy.util.**
-dontwarn com.mirrly.tgproxy.service.masque.**


