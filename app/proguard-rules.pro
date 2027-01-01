# The release build drops unused code and resources. Names are kept: the app is open source, and its logs and
# sync diagnostics name classes.
-dontobfuscate
# The native library finds these by name.
-keep class org.sonora.personal.NativeBridge { *; }
# The official core's bindings are reached through JNA, which finds classes, fields and callbacks by name, and
# the core itself calls NativeHost by name.
-keep class com.sun.jna.** { *; }
-keep class org.sonorahq.sonora.** { *; }
-dontwarn java.awt.**
# Google's Cast library finds this by the name the manifest gives.
-keep class org.sonora.personal.CastSetup { *; }
# Spotify's App Remote reads and writes its messages by reflection.
-keep class com.spotify.protocol.** { *; }
-keep class com.spotify.android.appremote.** { *; }
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod
-dontwarn com.spotify.**
