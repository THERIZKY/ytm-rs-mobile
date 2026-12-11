# Keep JNA runtime classes and native callbacks required by UniFFI.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-dontwarn java.awt.**

# Keep generated UniFFI bindings and JNA interface definitions.
-keep class com.ytm.mobile.ffi.** { *; }
