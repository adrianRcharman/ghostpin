# Scoped R8 / ProGuard rules (no blanket keep of com.ghostpin.app.**)
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, SourceFile, LineNumberTable

# kotlinx.serialization
-keepclassmembers class * {
    @kotlinx.serialization.Serializable *;
}
-keep,allowobfuscation,allowshrinking class kotlinx.serialization.internal.** { *; }
-keep,includedescriptorclasses class com.ghostpin.app.**$$serializer { *; }
-keepclassmembers class com.ghostpin.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.ghostpin.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room Database, Entities & DAOs
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class com.ghostpin.app.data.db.GhostPinDatabase_Impl { *; }

# Keep AndroidManifest entrypoints (Activities, Services, Receivers)
-keep public class * extends android.app.Application
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.appwidget.AppWidgetProvider

# Keep Koin ViewModels & reflection constructors
-keep class * extends androidx.lifecycle.ViewModel { *; }

# MapLibre JNI classes
-keep class org.maplibre.** { *; }
-dontwarn org.maplibre.**

# Ktor CIO / WebSockets / SLF4J
-keep class io.ktor.** { *; }
-dontwarn io.ktor.**
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**

# ZXing
-dontwarn com.google.zxing.**

# Google Play Services Location
-dontwarn com.google.android.gms.**

# OkHttp optional platform classes
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
