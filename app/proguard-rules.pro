# The release build drops unused code and resources. Names are kept: the app is open source, and its logs and
# sync diagnostics name classes.
-dontobfuscate
# The native library finds these by name.
-keep class org.sonora.personal.NativeBridge { *; }
# Google's Cast library finds this by the name the manifest gives.
-keep class org.sonora.personal.CastSetup { *; }
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod
