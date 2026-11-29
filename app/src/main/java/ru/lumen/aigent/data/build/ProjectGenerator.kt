package ru.lumen.aigent.data.build

/**
 * Генератор Android-проекта: собирает минимальный Gradle-проект из спецификации.
 * Используется инструментом агента `create_android_project`.
 *
 * Спецификация — то, что просит пользователь; агент заполняет поля,
 * остальное (Gradle, manifest, MainActivity) генерируется здесь.
 */
object ProjectGenerator {

    /** Параметры генерируемого проекта. */
    data class Spec(
        val appName: String,
        val packageName: String,
        /** Заголовок на главном экране. */
        val title: String = appName,
        /** Текст-подсказка под заголовком. */
        val subtitle: String = "",
        /** Простой экран-счётчик (включить/выключить). */
        val counter: Boolean = false,
        val compileSdk: Int = 34,
        val minSdk: Int = 24,
        val targetSdk: Int = 34,
    )

    /** Имя приложения → безопасный идентификатор проекта. */
    fun projectDirName(appName: String): String =
        appName.trim().lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-').ifBlank { "app" }

    /** Пакет: ru.lumen.generated.<project> (если пакет не задан корректно). */
    fun safePackage(pkg: String, appName: String): String {
        val cleaned = pkg.trim()
        val valid = cleaned.matches(Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+"))
        return if (valid) cleaned else "ru.lumen.generated.${projectDirName(appName).replace('-', '_')}"
    }

    /** Все файлы проекта: путь (относительный) → содержимое. */
    fun files(spec: Spec): Map<String, String> {
        val pkg = safePackage(spec.packageName, spec.appName)
        val pkgPath = pkg.replace('.', '/')
        val appLabel = spec.appName.replace("\"", "")
        return mapOf(
            "settings.gradle.kts" to settingsGradle(spec),
            "build.gradle.kts" to rootBuildGradle(spec),
            "gradle.properties" to gradleProperties(),
            "gradle/wrapper/gradle-wrapper.properties" to wrapperProperties(),
            "app/build.gradle.kts" to appBuildGradle(spec, pkg),
            "app/src/main/AndroidManifest.xml" to manifest(pkg, appLabel),
            "app/src/main/java/$pkgPath/MainActivity.kt" to mainActivity(pkg, spec),
            "app/src/main/res/values/strings.xml" to stringsXml(appLabel),
            "app/src/main/res/values/themes.xml" to themesXml(),
        )
    }

    private fun settingsGradle(spec: Spec) = """
        pluginManagement {
            repositories { google(); mavenCentral(); gradlePluginPortal() }
        }
        dependencyResolutionManagement {
            repositories { google(); mavenCentral() }
        }
        rootProject.name = "${projectDirName(spec.appName)}"
        include(":app")
    """.trimIndent()

    private fun rootBuildGradle(spec: Spec) = """
        plugins {
            id("com.android.application") version "8.2.2" apply false
            id("org.jetbrains.kotlin.android") version "1.9.22" apply false
        }
    """.trimIndent()

    private fun gradleProperties() = """
        org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
        android.useAndroidX=true
        kotlin.code.style=official
    """.trimIndent()

    private fun wrapperProperties() = """
        distributionBase=GRADLE_USER_HOME
        distributionPath=wrapper/dists
        distributionUrl=https\://services.gradle.org/distributions/gradle-8.7-bin.zip
        zipStoreBase=GRADLE_USER_HOME
        zipStorePath=wrapper/dists
    """.trimIndent()

    private fun appBuildGradle(spec: Spec, pkg: String) = """
        plugins {
            id("com.android.application")
            id("org.jetbrains.kotlin.android")
        }
        android {
            namespace = "$pkg"
            compileSdk = ${spec.compileSdk}
            defaultConfig {
                applicationId = "$pkg"
                minSdk = ${spec.minSdk}
                targetSdk = ${spec.targetSdk}
                versionCode = 1
                versionName = "1.0"
            }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            kotlinOptions { jvmTarget = "17" }
        }
        dependencies {
            implementation("androidx.core:core-ktx:1.12.0")
            implementation("androidx.appcompat:appcompat:1.6.1")
        }
    """.trimIndent()

    private fun manifest(pkg: String, label: String) = """
        <?xml version="1.0" encoding="utf-8"?>
        <manifest xmlns:android="http://schemas.android.com/apk/res/android">
            <application
                android:allowBackup="true"
                android:label="$label"
                android:theme="@style/Theme.Generated">
                <activity android:name=".MainActivity" android:exported="true">
                    <intent-filter>
                        <action android:name="android.intent.action.MAIN" />
                        <category android:name="android.intent.category.LAUNCHER" />
                    </intent-filter>
                </activity>
            </application>
        </manifest>
    """.trimIndent()

    private fun mainActivity(pkg: String, spec: Spec): String =
        if (spec.counter) mainActivityCounter(pkg, spec) else mainActivitySimple(pkg, spec)

    private fun mainActivitySimple(pkg: String, spec: Spec) = """
        package $pkg

        import android.os.Bundle
        import android.widget.LinearLayout
        import android.widget.TextView
        import androidx.appcompat.app.AppCompatActivity

        class MainActivity : AppCompatActivity() {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                val layout = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(48, 96, 48, 48)
                }
                layout.addView(TextView(this).apply {
                    text = "${spec.title.replace("\"", "\\\"")}"
                    textSize = 24f
                })
                val sub = "${spec.subtitle.replace("\"", "\\\"")}"
                if (sub.isNotBlank()) {
                    layout.addView(TextView(this).apply {
                        text = sub
                        textSize = 16f
                    })
                }
                setContentView(layout)
            }
        }
    """.trimIndent()

    private fun mainActivityCounter(pkg: String, spec: Spec) = """
        package $pkg

        import android.os.Bundle
        import android.widget.Button
        import android.widget.LinearLayout
        import android.widget.TextView
        import androidx.appcompat.app.AppCompatActivity

        class MainActivity : AppCompatActivity() {
            private var count = 0
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                val label = TextView(this).apply { text = "${'$'}count"; textSize = 48f }
                val button = Button(this).apply {
                    text = "Увеличить"
                    setOnClickListener { count++; label.text = "${'$'}count" }
                }
                val layout = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(48, 96, 48, 48)
                    addView(TextView(this@MainActivity).apply {
                        text = "${spec.title.replace("\"", "\\\"")}"
                        textSize = 24f
                    })
                    addView(label)
                    addView(button)
                }
                setContentView(layout)
            }
        }
    """.trimIndent()

    private fun stringsXml(label: String) = """
        <?xml version="1.0" encoding="utf-8"?>
        <resources>
            <string name="app_name">$label</string>
        </resources>
    """.trimIndent()

    private fun themesXml() = """
        <?xml version="1.0" encoding="utf-8"?>
        <resources>
            <style name="Theme.Generated" parent="Theme.AppCompat.DayNight.NoActionBar" />
        </resources>
    """.trimIndent()
}
