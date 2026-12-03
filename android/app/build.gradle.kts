import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val packageJson = JsonSlurper().parse(rootProject.file("../package.json")) as Map<*, *>
val appVersion = packageJson["version"] as? String
    ?: error("package.json must have a string version")
val components = appVersion.split('.')
require(components.size in 2..3 && components.all { it.matches(Regex("[0-9]+")) }) {
    "package.json version must be major.minor or major.minor.patch: $appVersion"
}
val major = components[0].toInt()
val minor = components[1].toInt()
val patch = components.getOrNull(2)?.toInt() ?: 0
require(minor in 0..99 && patch in 0..99) {
    "Minor and patch versions must be between 0 and 99"
}
val computedVersionCode = major.toLong() * 10_000 + minor * 100 + patch
require(computedVersionCode in 1..Int.MAX_VALUE) { "Android versionCode is out of range" }

val releaseStorePath = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull
val releaseStorePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull
val hasReleaseSigning = listOf(
    releaseStorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword
).all { !it.isNullOrEmpty() }

android {
    namespace = "dev.ns03.gasnotify"
    // The current Compose BOM requires API 37.1 rather than the 37.0 base SDK.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "dev.ns03.gasnotify"
        minSdk = 29
        targetSdk = 37
        versionCode = computedVersionCode.toInt()
        versionName = appVersion
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    sourceSets.getByName("main").assets.directories.add(rootProject.file("../config").absolutePath)

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
}
