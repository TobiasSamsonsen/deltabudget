buildscript {
    // AGP 9 has built-in Kotlin support; this pins it to the same version as the compiler plugins.
    dependencies { classpath(libs.kotlin.gradle) }
}
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}
