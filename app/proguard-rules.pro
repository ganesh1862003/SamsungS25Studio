# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.s25studio.**$$serializer { *; }
-keepclassmembers class com.s25studio.** { *** Companion; }
-keepclasseswithmembers class com.s25studio.** { kotlinx.serialization.KSerializer serializer(...); }
# ML Kit / CameraX ship their own consumer rules.
-dontwarn com.google.errorprone.annotations.**
