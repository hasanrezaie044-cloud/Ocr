# Tesseract4Android uses JNI; keep its bridge classes.
-keep class com.googlecode.tesseract.android.** { *; }
-keep class cz.adaptech.tesseract4android.** { *; }
-dontwarn com.googlecode.tesseract.android.**
# Room generated code
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }
