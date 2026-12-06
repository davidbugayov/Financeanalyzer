plugins {
    id("com.android.application") version "8.13.2"
}

android {
    namespace = "com.davidbugayov.financeanalyzer"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.davidbugayov.financeanalyzer"
        minSdk = 26
        targetSdk = 36
        versionCode = 62
        versionName = "2.36.rs"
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
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
