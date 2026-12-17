# ==============================================================================
# UniFFI + JNA Native Bridge
# ==============================================================================
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class uniffi.** { *; }
-keep class com.ytm.mobile.ffi.** { *; }
-keep interface com.ytm.mobile.ffi.SyncPlayListener { *; }
-keep class * implements com.ytm.mobile.ffi.SyncPlayListener { *; }
-keep class com.ytm.mobile.playback.SyncPlayManager { *; }
-keep class com.ytm.mobile.playback.SyncPlayManager$* { *; }
-keep class com.ytm.mobile.playback.SyncConnectionStatus { *; }
-keep class com.ytm.mobile.playback.SyncMemberUi { *; }
-keep class com.ytm.mobile.playback.SyncFeedbackMessage { *; }
-keep class com.ytm.mobile.playback.SyncPlayUiState { *; }
-keep class com.ytm.mobile.playback.SyncPlayMetrics { *; }
-keep class com.ytm.mobile.playback.SyncPlaybackBridge { *; }
-keepclassmembers class * extends com.sun.jna.Structure {
    public <fields>;
    public <init>(...);
}
-keepclassmembers class * implements com.sun.jna.Callback {
    *;
}
-dontwarn java.awt.**
-dontwarn java.beans.**

# ==============================================================================
# Media3 / ExoPlayer / MediaSessionService
# ==============================================================================
-keep class androidx.media3.** { *; }
-keep class com.ytm.mobile.playback.PlaybackService { *; }
-keepclassmembers class * extends androidx.media3.exoplayer.audio.AudioProcessor { *; }
-dontwarn androidx.media3.**

# ==============================================================================
# OkHttp / Okio / Conscrypt
# ==============================================================================
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ==============================================================================
# Kotlin Coroutines / Android AudioFX / Palette
# ==============================================================================
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keep class android.media.audiofx.** { *; }
-dontwarn kotlinx.coroutines.**
