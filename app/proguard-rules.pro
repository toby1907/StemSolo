# StemSolo R8 / ProGuard Release Rules

# Keep TensorFlow Lite JNI classes and native methods intact
-keep class org.tensorflow.lite.** { *; }
-keepclassmembers class org.tensorflow.lite.** {
    native <methods>;
}
-dontwarn org.tensorflow.lite.**

# Keep Android service, activity, and FileProvider entry points
-keep public class com.stemsolo.app.MainActivity
-keep public class com.stemsolo.app.service.StemSoloService
-keep class androidx.core.content.FileProvider { *; }

# Keep Kotlin Coroutines metadata & enum values used via entries/valueOf
-keepclassmembers enum com.stemsolo.app.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
