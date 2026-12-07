# kotlinx.serialization: keep generated serializers for our DTOs.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keep,includedescriptorclasses class com.fam.app.**$$serializer { *; }
-keepclassmembers class com.fam.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.fam.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
