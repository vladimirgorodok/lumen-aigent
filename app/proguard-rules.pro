# Правила R8/ProGuard для Lumen AIgent (release-сборка).

# --- Kotlinx Serialization ---
-keepattributes *Annotation*, InnerClasses, Signature, RuntimeVisibleAnnotations
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class ru.lumen.aigent.**$$serializer { *; }
-keepclassmembers class ru.lumen.aigent.** {
    *** Companion;
}
-keepclasseswithmembers class ru.lumen.aigent.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# --- Модели данных (сериализуются в JSON) ---
-keep class ru.lumen.aigent.domain.model.** { *; }
-keep class ru.lumen.aigent.data.db.** { *; }
-keep class ru.lumen.aigent.data.settings.** { *; }
-keep class ru.lumen.aigent.data.update.** { *; }

# --- OkHttp / Okio ---
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# --- Tink / security-crypto (EncryptedSharedPreferences) ---
-dontwarn com.google.crypto.tink.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-keep class com.google.crypto.tink.** { *; }

# --- Room ---
-keep class * extends androidx.room.RoomDatabase { *; }
-dontwarn androidx.room.paging.**

# --- Coil ---
-dontwarn coil.**

# --- exp4j ---
-keep class net.objecthunter.exp4j.** { *; }

# --- Compose ---
-dontwarn androidx.compose.**

# Сохраняем имена для читаемых стектрейсов
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
