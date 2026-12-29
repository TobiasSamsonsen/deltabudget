plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.deltabudget"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "app.deltabudget"
        // 31 is the first release with the Material You system colours the widget is themed with.
        minSdk = 31
        targetSdk = 36
        versionCode = 12
        versionName = "1.6.5"
    }
    // Set in ~/.gradle/gradle.properties, never in the repository. Without it, the debug key is used.
    val releaseStore = providers.gradleProperty("deltaBudget.storeFile").orNull
    if (releaseStore != null) {
        signingConfigs.create("release") {
            val secret = providers.gradleProperty("deltaBudget.password").get()
            storeFile = file(releaseStore)
            storePassword = secret
            keyAlias = "deltabudget"
            keyPassword = secret
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName(if (releaseStore != null) "release" else "debug")
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.core.ktx)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
}
