# Add project specific ProGuard rules here.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class okhttp3.internal.publicsuffix.PublicSuffixDatabase { *; }

# Keep data classes used by kotlinx.serialization (models, cache, preferences)
-keep class crucible.lens.data.** { *; }

# Keep AndroidSVG (used via reflection by Coil SVG)
-keep class com.caverock.androidsvg.** { *; }

# Kotlin serialization
-keepattributes Signature, RuntimeVisibleAnnotations, *Annotation*
-keep class kotlinx.serialization.** { *; }
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class crucible.lens.**$$serializer { *; }
-keepclassmembers class crucible.lens.** {
    *** Companion;
}
-keepclasseswithmembers class crucible.lens.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class * {
    @kotlinx.serialization.* <methods>;
}
