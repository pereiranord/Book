# Argon2 (JNI)
-keep class com.lambdapioneer.argon2kt.** { *; }

# Modelos serializados do Book
-keep @kotlinx.serialization.Serializable class com.pereiranord.book.** { *; }
-keepclassmembers class com.pereiranord.book.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# Tink
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
