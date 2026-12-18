# LocalFlow Android release rules.
# Kotlin Serialization, Room, and Hilt ship consumer rules; keep app domain models explicit.
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-keep class com.localflow.android.model.** { *; }
-keep class com.localflow.android.data.bundle.** { *; }
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.localflow.android.**$$serializer { *; }
-keepclassmembers class com.localflow.android.** { *** Companion; }
-keepclasseswithmembers class com.localflow.android.** { kotlinx.serialization.KSerializer serializer(...); }
-dontwarn org.jetbrains.annotations.**
