# UniFFI + JNA bindings
-keep class uniffi.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Structure { *; }
-keep class * implements com.sun.jna.Callback { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Kotlin metadata & coroutines
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions
-keepclassmembers class kotlin.Metadata { *; }

# Keep Media3 / ExoPlayer / OkHttp / Coil classes referenced reflectively
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
-dontwarn java.awt.**

# Keep our app's Service / Activity / FileProvider / UniFFI models
-keep class com.grapedjuice.ytmrs.YtmApplication { *; }
-keep class com.grapedjuice.ytmrs.MainActivity { *; }
-keep class com.grapedjuice.ytmrs.PlaybackService { *; }
-keep class com.grapedjuice.ytmrs.cast.** { *; }
