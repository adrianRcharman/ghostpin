# Keep GhostPin domain, models, and serialization
-keep class com.ghostpin.app.** { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keepclassmembers class * {
    @kotlinx.serialization.Serializable *;
}
-keep,allowobfuscation,allowshrinking class kotlinx.serialization.internal.** { *; }

# Keep MapLibre JNI classes
-keep class org.maplibre.** { *; }
-dontwarn org.maplibre.**

# Keep Ktor CIO / WebSockets
-keep class io.ktor.** { *; }
-dontwarn io.ktor.**
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**

# Keep Room entities & DAOs
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.**
