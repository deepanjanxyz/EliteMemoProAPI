# Ktor CIO + kotlinx.serialization keep rules for release builds
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.deepanjanxyz.notepad.core.webui.**$$serializer { *; }
-keepclassmembers class com.deepanjanxyz.notepad.core.webui.** {
    *** Companion;
}
-keepclasseswithmembers class com.deepanjanxyz.notepad.core.webui.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Ktor engine & SLF4J optional bindings
-dontwarn io.ktor.**
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**
