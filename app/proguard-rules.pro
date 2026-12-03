-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
# kotlinx.serialization keeps generated serializers via its bundled rules.
-keep,includedescriptorclasses class com.osteradamapps.clockin.**$$serializer { *; }
-keepclassmembers class com.osteradamapps.clockin.** { *** Companion; }
-keepclasseswithmembers class com.osteradamapps.clockin.** { kotlinx.serialization.KSerializer serializer(...); }
# OkHttp
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
