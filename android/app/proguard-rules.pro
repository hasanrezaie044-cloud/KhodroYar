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

# 7.1.0: the UVDoc engine (libkydewarp.so) binds these by JNI name.
-keep class com.khodroyar.app.scanner.dewarp.UvDocNative { native <methods>; }
