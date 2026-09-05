# kotlinx.serialization keeps its generated serializers via companions.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class app.pdfmaster.** {
    *** Companion;
}
-keepclasseswithmembers class app.pdfmaster.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.pdfmaster.core.model.**$$serializer { *; }

# Navigation type-safe routes are resolved reflectively from their serializers.
-keep class app.pdfmaster.feature.**Route { *; }
-keep class app.pdfmaster.feature.**Route$$serializer { *; }

# MediaPipe configures its native graph through protobuf-lite messages whose
# fields are read reflectively, so R8 shrinking silently removes them and the
# model fails to load with "Field modelPath_ ... not found".
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
-dontwarn com.google.mediapipe.**
