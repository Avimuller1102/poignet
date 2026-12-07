# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class fr.poignet.core.** { *** Companion; }
-keepclasseswithmembers class fr.poignet.core.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class fr.poignet.core.**$$serializer { *; }
-keep class fr.poignet.core.** { *; }
# OkHttp
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
