# R8 rules for release builds (isMinifyEnabled = true).
# Most libraries used here ship their own consumer rules (kotlinx.serialization, Room, WorkManager, OkHttp, Coil,
# Credential Manager, Play Integrity). Only app-specific needs are listed.

# Keep line numbers in crash stack traces, but hide the original source file name.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute x

# Strip verbose and debug logging from release builds (Log.e and Log.w stay for crash diagnosis).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# kotlinx.serialization: keep generated serializers of @Serializable classes (belt and braces next to the library's rules).
-keepclassmembers @kotlinx.serialization.Serializable class com.rk.betanalyst.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.rk.betanalyst.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room entities and DAOs are generated and referenced by name from generated code: covered by Room's rules.
# WorkManager instantiates workers by class name.
-keep class * extends androidx.work.ListenableWorker { <init>(...); }
