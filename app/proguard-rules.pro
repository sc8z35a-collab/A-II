# Keep Media3 / ExoPlayer runtime reflection entrypoints (extractors, decoders, session)
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Keep Guava concurrent primitives used by Media3 MediaSession / ListenableFuture
-keep class com.google.common.util.concurrent.** { *; }
-dontwarn com.google.common.**
-dontwarn org.checkerframework.**
-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn sun.misc.Unsafe

# Keep Android manifest components & ViewModel constructors instantiated by reflection
-keep public class com.aii.player.AiiApplication
-keep public class com.aii.player.MainActivity
-keep public class com.aii.player.playback.PlaybackService
-keep public class com.aii.player.ui.MainViewModel {
    public <init>(android.app.Application);
}

# Preserve clean stack traces while allowing R8 to optimize and shrink application code
-keepattributes SourceFile,LineNumberTable
