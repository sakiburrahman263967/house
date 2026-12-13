# MPV (mpvRex-libmpv) — native JNI bridge; renaming breaks System.loadLibrary callbacks
-keep class is.xyz.mpv.** { *; }
-keep class is.xyz.mpv.MPVLib { *; }
-keep class is.xyz.mpv.MPVLib$* { *; }
-dontwarn is.xyz.mpv.**

# Rust/UniFFI bindings
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class com.sakib.mymoviehouse.download.RustEngineBridge { *; }
-keep class com.sakib.mymoviehouse.download.PlatformRustEngineBridge { *; }

# Gson models
-keep class com.sakib.mymoviehouse.data.model.** { *; }
-keep class com.sakib.mymoviehouse.data.remote.** { *; }

# Coil
-keep class coil.** { *; }
-dontwarn coil.**

# Keep all data classes
-keep class kotlin.Metadata { *; }

# JNA references desktop AWT classes that do not exist on Android (run #98 R8 missing classes)
-dontwarn java.awt.**

# UniFFI generated bindings use JNA reflection (structures/callbacks) — renaming breaks them.
# Release v2.0.1 crashed instantly on launch while debug ran smooth (12 Dec 2026).
-keep class uniffi.** { *; }
-keep interface uniffi.** { *; }

# App code: Gson models, Room entities and JNA callbacks rely on reflection.
-keep class com.sakib.mymoviehouse.** { *; }
-keepattributes Signature, *Annotation*, EnclosingMethod, InnerClasses, Exceptions

# Gson / NanoHTTPD / Jsoup reflection safety
-keep class com.google.gson.** { *; }
-dontwarn com.google.gson.**
-keep class org.nanohttpd.** { *; }
-dontwarn org.nanohttpd.**
-keep class org.jsoup.** { *; }
-dontwarn org.jsoup.**
