buildscript {
    dependencies {
        // O AGP 9 já compila Kotlin; esta linha só fixa a versão usada.
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
