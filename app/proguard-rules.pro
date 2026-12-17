# YA FATOU AI - ProGuard / R8 Release Rules

# Keep Firestore & domain data models
-keep class com.example.model.** { *; }
-keepclassmembers class com.example.model.** { *; }

# Keep Room database entities & DAOs
-keep class com.example.data.local.** { *; }
-keep @androidx.room.Entity class *
-keepclassmembers @androidx.room.Entity class * { *; }

# Keep Firebase & Google Credential Manager reflection classes
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes *Annotation*
-keepclassmembers class * {
    @com.google.firebase.firestore.PropertyName <fields>;
    @com.google.firebase.firestore.PropertyName <methods>;
    @com.google.firebase.firestore.DocumentId <fields>;
}

# OkHttp & Kotlin Coroutines
-dontwarn okhttp3.**
-dontwarn okio.**
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
