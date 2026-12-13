# R8 rules for the minified builds (release and sideload).
#
# The app reaches native code in two places, and both are called by *name* from
# Java or from C, so R8 cannot see the edges and would otherwise strip or rename
# them: Tesseract4Android (Persian text) and ONNX Runtime (the digit CRNN).

# --- Tesseract4Android -----------------------------------------------------
# TessBaseAPI is a thin Java wrapper over libtess/libtesseract, and the JNI
# layer resolves these methods by exact name.  Renaming them breaks every text
# call with an UnsatisfiedLinkError at runtime -- which cannot be caught at build
# time, so the keep is mandatory rather than defensive.
-keep class com.googlecode.tesseract.android.** { *; }
-dontwarn com.googlecode.tesseract.android.**
-keepclasseswithmembernames class * {
    native <methods>;
}

# --- ONNX Runtime ----------------------------------------------------------
# The ORT Java API loads its native library and reflects over the tensor types.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# --- Room ------------------------------------------------------------------
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }

# Keep line numbers so a crash report stays useful; the file-name attribute is
# dropped, which is what makes the mapping recoverable only through mapping.txt.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# The offline document SDK's OpenCV JNI resolves Java classes by their names.
-keep class org.opencv.** { *; }
