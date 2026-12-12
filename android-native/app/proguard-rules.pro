# LibVLC uses JNI/native entry points in these public API classes.
-keep class org.videolan.libvlc.LibVLC { *; }
-keep class org.videolan.libvlc.Media { *; }
-keep class org.videolan.libvlc.MediaPlayer { *; }
-keep class org.videolan.libvlc.util.VLCVideoLayout { *; }

# UniFFI generated API and JNA callback/structure machinery depend on stable names.
-keep class uniffi.mmh_downloader.** { *; }
-keep class com.sun.jna.Native { *; }
-keep class com.sun.jna.Pointer { *; }
-keep class com.sun.jna.Structure { *; }
-keep class com.sun.jna.Callback { *; }
-keep class com.sun.jna.Library { *; }
-keep class com.sun.jna.Function { *; }
-keep class com.sun.jna.Memory { *; }
-keep class com.sun.jna.NativeLibrary { *; }
-keep class com.sun.jna.CallbackReference { *; }

# Gson reflects over model fields; retain generic signatures and field names.
-keepattributes Signature,RuntimeVisibleAnnotations,AnnotationDefault
-keepclassmembers class com.sakib.mymoviehouse.data.model.** { <fields>; }

# Preserve the app's Coil ImageLoaderFactory implementation and factory method.
-keep class com.sakib.mymoviehouse.MyMovieHouseApplication {
    public <init>();
    public coil.ImageLoader newImageLoader();
}
