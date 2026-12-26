# R8 rules for the Android release build (composeApp/build.gradle.kts, buildTypes.release).
# Libraries bring their own rules; these cover what only the app knows.

# libccp_ffi.so exports its JNI functions under this class and these method names
# (cavchat-p2p docs/ENGINE_API.md "JNI").
-keep class com.bitlakelab.cavchat.p2p.CcpNative { *; }

# KmpAuthSession.isRevocation recognises Firebase's "the user is gone" error by its class name.
-keepnames class **.FirebaseAuthInvalidUserException

# Crash reports keep their line numbers; Play deobfuscates the rest with the bundle's mapping.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
