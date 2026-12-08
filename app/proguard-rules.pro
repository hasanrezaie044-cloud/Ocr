# R8 rules for the minified builds (release and sideload).
#
# The app reaches native code through JNA against the platform libtesseract,
# and through ONNX Runtime for the digit CRNN.  Both are called by *name* from
# Java/Kotlin through reflection or JNI, so R8 cannot see the edges and would
# otherwise strip or rename them.

# --- JNA -------------------------------------------------------------------
# JNA ships native libraries and resolves the Java side of the bridge by name
# from C (libjnidispatch).  Renaming or removing these breaks every call into
# libtesseract with an UnsatisfiedLinkError, so keep the whole package.
-keep class com.sun.jna.** { *; }
-dontwarn com.sun.jna.**
-keepclassmembers class * extends com.sun.jna.** { public <methods>; }
-keep class * implements com.sun.jna.** { *; }
-keepclassmembers class * implements com.sun.jna.Library { *; }
-keepclassmembers class * implements com.sun.jna.PointerType { *; }
-keepclassmembers class * implements com.sun.jna.Callback { *; }

# ONNX Runtime is a Java wrapper over a JNI library and loads its classes from
# C as well.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Room generates implementations referenced only from its own generated code.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }

# Keep line numbers so a crash report stays useful; the file-name attribute is
# dropped, which is what makes the mapping recoverable only through mapping.txt.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
