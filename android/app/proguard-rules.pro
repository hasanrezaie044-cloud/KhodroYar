# Room
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**
# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.khodroyar.app.data.legacy.** { *; }
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    static <1>$Companion Companion;
    *** Companion;
    static **$* *;
}
-keepclasseswithmembers class ** { kotlinx.serialization.KSerializer serializer(...); }

# WorkManager instantiates workers reflectively; keep our reminder worker intact.
-keep class com.khodroyar.app.notifications.** { *; }
-keep class * extends androidx.work.ListenableWorker { <init>(...); }
# Annotation-only artifacts pulled in for R8 (jsr305 / error_prone).
-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.annotations.**

# Big round PART B: the offline report-reader runtime (libkyvision.so) binds these by JNI name.
-keep class com.khodroyar.app.vision.VisionNative { native <methods>; }
-keep interface com.khodroyar.app.vision.VisionNative$TokenListener { boolean onToken(java.lang.String, float); }

# 7.2.0: the offline assistant engine (agent_jni.cpp, same libkyvision) binds these by JNI name. Without the
# listener rule R8 renames onText and every generation fails with "bad_listener" on the phone.
-keep class com.khodroyar.app.ai.local.AgentNative { native <methods>; }
-keep interface com.khodroyar.app.ai.local.AgentNative$TextListener { boolean onText(java.lang.String); }

# 7.1.0: the UVDoc engine (libkydewarp.so) binds these by JNI name.
-keep class com.khodroyar.app.scanner.dewarp.UvDocNative { native <methods>; }
