plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    id("com.chaquo.python")
}

android {
    namespace = "dev.brahmkshatriya.echo.extension.android"
    compileSdk = 36
    defaultConfig {
        minSdk = 24
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        consumerProguardFiles("consumer-rules.pro")
    }
}

kotlin {
    jvmToolchain(17)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    api(project(":ext"))
    compileOnly(libs.coroutines.core)
    compileOnly(libs.kotlin.stdlib)
}

chaquopy {
    defaultConfig {
        version = "3.10"
        providers.gradleProperty("chaquopyBuildPython").orNull?.let { buildPython(it) }
        pip {
            install("yandex-music==3.2.2")
        }
    }
}
