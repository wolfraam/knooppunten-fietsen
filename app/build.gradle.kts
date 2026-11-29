import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.aboutlibraries)
}

/**
 * Uploadsleutel voor de Play Store: uit `keystore.properties` in de projectmap (niet in git) of
 * uit omgevingsvariabelen. Zonder sleutel wordt de release-build niet ondertekend.
 */
val releaseKeystore: Map<String, String>? = run {
    val file = rootProject.file("keystore.properties")
    val props = Properties().apply { if (file.exists()) file.inputStream().use { load(it) } }
    fun value(key: String, env: String) = props.getProperty(key) ?: System.getenv(env)
    val storeFile = value("storeFile", "KNOOPPUNTEN_KEYSTORE") ?: return@run null
    mapOf(
        "storeFile" to storeFile,
        "storePassword" to (value("storePassword", "KNOOPPUNTEN_KEYSTORE_PASSWORD") ?: ""),
        "keyAlias" to (value("keyAlias", "KNOOPPUNTEN_KEY_ALIAS") ?: ""),
        "keyPassword" to (value("keyPassword", "KNOOPPUNTEN_KEY_PASSWORD") ?: ""),
    )
}

android {
    namespace = "io.github.wolfraam.knooppunten"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.wolfraam.knooppunten"
        minSdk = 26
        targetSdk = 37
        // De release-workflow geeft deze mee vanuit de git-tag (-PversionCode=… -PversionName=…).
        versionCode = providers.gradleProperty("versionCode").orNull?.toInt() ?: 1
        versionName = providers.gradleProperty("versionName").orNull ?: "0.1"
    }

    androidResources {
        // De app is alleen Nederlands: vertalingen van bibliotheken in andere talen weglaten.
        localeFilters += listOf("nl")
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = rootProject.file(releaseKeystore.getValue("storeFile"))
                storePassword = releaseKeystore.getValue("storePassword")
                keyAlias = releaseKeystore.getValue("keyAlias")
                keyPassword = releaseKeystore.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

aboutLibraries {
    export {
        // Ontwikkelaars en financiering tonen we niet; scheelt ruimte in de APK.
        excludeFields.addAll("developers", "funding")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.maplibre.android)
    implementation(libs.okhttp)
    implementation(libs.aboutlibraries.core)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
}
