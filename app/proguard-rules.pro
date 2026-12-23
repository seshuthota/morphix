# Names stay readable in logs, crash reports and the messages that show an exception's class.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# NewPipe runs YouTube's player JavaScript in Rhino, which finds its own classes by name.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn java.beans.**
-dontwarn javax.script.**

# Protobuf lite reads the fields of generated messages by name.
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }

# ONNX Runtime's native library calls back into these classes.
-keep class ai.onnxruntime.** { *; }
