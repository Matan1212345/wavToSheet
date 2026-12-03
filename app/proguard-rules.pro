# R8 shrinks and obfuscates release builds. Libraries bring their own keep rules; these cover what
# R8 can't see. The emulator smoke test in CI runs the shrunk build through the whole pipeline.

# Line numbers for crash reports. Class and method names are decoded with the build's
# mapping-N.zip from its release (MAINTAINING.md, "Crash reports").
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ONNX Runtime's native library finds its Java classes, fields and methods by name (JNI).
-keep class ai.onnxruntime.** { *; }

# The sheet viewer page calls these from JavaScript.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
