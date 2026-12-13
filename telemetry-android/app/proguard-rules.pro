# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class lv.macibu.telemetry.**$$serializer { *; }
-keepclassmembers class lv.macibu.telemetry.** { *** Companion; }
-keepclasseswithmembers class lv.macibu.telemetry.** { kotlinx.serialization.KSerializer serializer(...); }
# SQLCipher
-keep class net.zetetic.database.** { *; }
# osmdroid
-dontwarn org.osmdroid.**
