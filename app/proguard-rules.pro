# BD Dialer Pro — R8 rules for release builds.

# ---- kotlinx.serialization ----
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.bdlookup.dialer.**$$serializer { *; }
-keepclassmembers class com.bdlookup.dialer.** {
    *** Companion;
}
-keepclasseswithmembers class com.bdlookup.dialer.** {
    kotlinx.serialization.KSerializer serializer(...);
}
# Backup / preference JSON models must keep their field names for forward/backward compatibility.
-keep @kotlinx.serialization.Serializable class com.bdlookup.dialer.** { *; }

# ---- OkHttp / Okio ----
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ---- Telecom entry points (also referenced from the manifest, kept for clarity) ----
-keep class com.bdlookup.dialer.telecom.DialerInCallService { *; }
-keep class com.bdlookup.dialer.telecom.IncomingCallScreeningService { *; }

# Strip verbose logging from release builds.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
