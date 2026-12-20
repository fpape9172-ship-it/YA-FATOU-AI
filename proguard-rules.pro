# YA FATOU AI - ProGuard / R8 Release Rules

# Keep domain data models
-keep class com.example.model.** { *; }
-keepclassmembers class com.example.model.** { *; }

# Keep Room database entities & DAOs
-keep class com.example.data.local.** { *; }
-keep @androidx.room.Entity class *
-keepclassmembers @androidx.room.Entity class * { *; }

# OkHttp & Kotlin Coroutines
-dontwarn okhttp3.**
-dontwarn okio.**
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}
