# The release build drops unused code and resources. Names are kept: the app is open source, and its logs and
# sync diagnostics name classes.
-dontobfuscate
# The native library finds these by name.
-keep class org.sonora.personal.NativeBridge { *; }
# rustls-platform-verifier calls its Kotlin half by name to check certificates against Android's trust store.
-keep, includedescriptorclasses class org.rustls.platformverifier.** { *; }
# Google's Cast library finds this by the name the manifest gives.
-keep class org.sonora.personal.CastSetup { *; }
# Spotify's App Remote reads and writes its messages by reflection.
-keep class com.spotify.protocol.** { *; }
-keep class com.spotify.android.appremote.** { *; }
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod
-dontwarn com.spotify.**
