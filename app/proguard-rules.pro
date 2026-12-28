# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Preserve Room entities and database classes
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# Preserve Gson / Retrofit / OkHttp model classes used for serialization
-keepattributes Signature, *Annotation*, EnclosingMethod, InnerClasses
-keep class com.simplenotes.Note { *; }
-keep class com.simplenotes.api.BibleResponse { *; }
-keep class com.simplenotes.api.BibleResponse$* { *; }
-keepclassmembers class com.simplenotes.api.BibleDownloader$* { <fields>; }
-dontwarn okhttp3.**
-dontwarn retrofit2.**

# Google API client & Drive API
-keepattributes *Annotation*
-keepclassmembers class * {
    @com.google.api.client.util.Key <fields>;
}
-dontwarn com.google.api.**
-dontwarn com.google.common.**
-dontwarn org.apache.http.**
