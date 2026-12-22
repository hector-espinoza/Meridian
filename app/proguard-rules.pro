# Keep kotlinx.serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.meridian.finance.data.remote.**$$serializer { *; }
-keepclassmembers class com.meridian.finance.data.remote.** {
    *** Companion;
}
-keep,includedescriptorclasses class com.meridian.finance.security.**$$serializer { *; }
-keepclassmembers class com.meridian.finance.security.** {
    *** Companion;
}
