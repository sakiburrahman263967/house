# LibVLC
-keep class org.videolan.libvlc.** { *; }
-keep class org.videolan.libvlc.util.** { *; }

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
