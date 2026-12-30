import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Single version source (semver); versionCode is derived as MAJOR*10000 + MINOR*100 + PATCH.
val appVersion: String = Properties().run {
    file("version.properties").inputStream().use { load(it) }
    getProperty("version")
}
val appVersionCode: Int = appVersion.split(".").map { it.toInt() }
    .let { (major, minor, patch) -> major * 10000 + minor * 100 + patch }

// Постоянная подпись сборок. Файл с путём к ключу и паролями лежит вне проекта; путь к нему даёт
// переменная VOICETUTOR_SIGNING. Без неё сборка подписывается обычным пробным ключом Android.
val signing: Properties? = System.getenv("VOICETUTOR_SIGNING")
    ?.let { File(it) }
    ?.takeIf { it.isFile }
    ?.let { file -> Properties().apply { file.inputStream().use { load(it) } } }

// Interface languages: English (res/values) plus every res/values-xx folder that has a strings.xml.
// Adding a translation file is enough to add a language to the app.
val uiLanguages: List<String> = listOf("en") + file("src/main/res").listFiles().orEmpty()
    .filter { it.isDirectory && File(it, "strings.xml").isFile }
    .mapNotNull { dir ->
        val name = dir.name.removePrefix("values-")
        when {
            // values-b+sr+Latn -> sr-Latn
            name.startsWith("b+") -> name.removePrefix("b+").replace("+", "-")
            // values-es -> es, values-pt-rBR -> pt-BR; other qualifiers (night, sw600dp) are not languages
            Regex("[a-z]{2,3}(-r[A-Z]{2})?").matches(name) -> name.replace("-r", "-")
            else -> null
        }
    }
    .sorted()

android {
    // Имя пакета в исходниках осталось от проекта-основы; у установленного приложения своё имя.
    namespace = "com.flux.englishtutor"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.voiceonlytutor"
        minSdk = 29
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersion
        buildConfigField("String", "UI_LANGUAGES", "\"${uiLanguages.joinToString(",")}\"")
    }

    androidResources {
        // Android 13+ shows the same languages under the app's language in system settings.
        generateLocaleConfig = true
    }

    signingConfigs {
        signing?.let { props ->
            create("own") {
                storeFile = File(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            if (signing != null) signingConfig = signingConfigs.getByName("own")
        }
        release {
            // Выбрасывает из файла для установки неиспользуемый код и картинки (иначе он весит 50 МБ
            // из-за библиотеки значков). В проекте нет кода, который ищет классы по имени, поэтому
            // отдельные правила не нужны.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            if (signing != null) signingConfig = signingConfigs.getByName("own")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
    // Android Auto: the media service, the steering-wheel buttons and the car connection.
    implementation("androidx.media:media:1.7.0")
    implementation("androidx.car.app:app:1.4.0")
    testImplementation("junit:junit:4.13.2")
}
