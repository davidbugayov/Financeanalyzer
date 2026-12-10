plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

android {
    namespace = "com.davidbugayov.financeanalyzer"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.davidbugayov.financeanalyzer"
        minSdk = 26
        targetSdk = 36
        versionCode = 63
        versionName = "2.37.rs"
    }

    val releaseStore = providers.environmentVariable("FINANCE_ANDROID_KEYSTORE")
    if (releaseStore.isPresent) {
        signingConfigs.create("release") {
            storeFile = file(releaseStore.get())
            storePassword = providers.environmentVariable("FINANCE_ANDROID_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("FINANCE_ANDROID_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("FINANCE_ANDROID_KEY_PASSWORD").get()
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }

    buildTypes.getByName("debug").applicationIdSuffix = ".debug"
    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3:1.3.1")
}
