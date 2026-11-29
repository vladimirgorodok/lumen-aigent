import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

// Ключи подписи release-сборки (keystore.properties не в git или из переменных окружения)
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "ru.lumen.aigent"
    compileSdk = 34

    defaultConfig {
        applicationId = "ru.lumen.aigent"
        minSdk = 31
        targetSdk = 34
        versionCode = 10
        versionName = "0.8.0"
    }

    signingConfigs {
        create("release") {
            val storePath = System.getenv("LUMEN_STORE_FILE")
                ?: keystoreProps.getProperty("storeFile")
            val storePass = System.getenv("LUMEN_STORE_PASSWORD")
                ?: keystoreProps.getProperty("storePassword")
            val alias = System.getenv("LUMEN_KEY_ALIAS")
                ?: keystoreProps.getProperty("keyAlias")
            val keyPass = System.getenv("LUMEN_KEY_PASSWORD")
                ?: keystoreProps.getProperty("keyPassword")
            if (storePath != null) {
                storeFile = rootProject.file(storePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Подписываем release, если найден keystore; иначе debug-подписью
            signingConfig = if (rootProject.file(
                    System.getenv("LUMEN_STORE_FILE") ?: keystoreProps.getProperty("storeFile") ?: "lumen-release.keystore"
                ).exists()
            ) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.8"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // Compose BOM
    val composeBom = platform("androidx.compose:compose-bom:2024.02.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Core / Activity / Lifecycle
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // DataStore (настройки)
    implementation("androidx.datastore:datastore-preferences:1.0.0")

    // Security (EncryptedSharedPreferences для ключей API)
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Сеть: OkHttp + SSE-стриминг
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-sse:4.12.0")

    // JSON
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")

    // Корутины
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")

    // Room: история чатов
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Markdown/image
    implementation("io.coil-kt:coil-compose:2.5.0")

    // Калькулятор (инструмент агента)
    implementation("net.objecthunter:exp4j:0.4.8")
}
