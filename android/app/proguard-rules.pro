# Keep annotations and generic signatures for Gson & reflection
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep Gson data models and @SerializedName fields
-keep class com.runtempo.android.model.** { *; }
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# Keep Media3 / OkHttp essentials
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class androidx.media3.** { *; }

# Keep Jetpack Compose runtime & immutable model markers
-keepclassmembers class androidx.compose.runtime.** { *; }
-dontwarn androidx.compose.**
