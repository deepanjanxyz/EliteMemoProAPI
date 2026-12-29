# kotlinx.serialization keep rules for release builds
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

# Ktor HTTP helpers and optional JVM bindings
-dontwarn io.ktor.**
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**

# Preserve HTTP core header/content-type handling in minified release builds
-keep class org.apache.hc.core5.http.ContentType { *; }
-keep class org.apache.hc.core5.http.protocol.ResponseContent { *; }
-keep class org.apache.hc.core5.http.message.BasicHeader { *; }
-keep class io.ktor.http.ContentType { *; }
-keep class io.ktor.http.ContentType$** { *; }
