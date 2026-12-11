# Keep Media3 / ExoPlayer runtime reflection entrypoints and audio verification classes
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
-keep class com.aii.player.playback.** { *; }
-keep class com.aii.player.verification.** { *; }
-keep class com.aii.player.data.model.** { *; }

# Keep Android service and application entrypoints
-keep public class com.aii.player.AiiApplication
-keep public class com.aii.player.MainActivity
-keep public class com.aii.player.playback.PlaybackService

# Optimize aggressively while keeping clean stacktraces
-keepattributes SourceFile,LineNumberTable
