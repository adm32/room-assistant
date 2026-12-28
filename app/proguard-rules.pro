# The app is open source, so names stay readable. That also keeps reflection and error reports simple.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# Protobuf finds the fields of its messages by their names
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }

# These are used from native code
-keep class com.example.microfeatures.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-keep class org.tensorflow.lite.** { *; }
-dontwarn com.google.ai.edge.litert.**
-dontwarn org.tensorflow.lite.**

# Tasker's library finds classes and their fields by their names
-keep class com.joaomgcd.taskerpluginlibrary.** { *; }
-keep class com.example.ava.tasker.** { *; }
-dontwarn com.joaomgcd.taskerpluginlibrary.**
