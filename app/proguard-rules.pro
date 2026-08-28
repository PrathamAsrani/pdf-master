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
