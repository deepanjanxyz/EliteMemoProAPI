plugins {
    id("notepad.android.application")
    // Applied on purpose: with it, AGP uses this Kotlin plugin instead of its built-in
    // Kotlin support, which is the path that fails to create the Android target.
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.deepanjanxyz.notepad.core"

    defaultConfig {
        applicationId = "com.deepanjanxyz.notepad.core"
        targetSdk = 37
        versionCode = 19
        versionName = "1.3.0-alpha01"
    }

    buildFeatures {
        compose = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":ipc-contract"))

    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.78.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
}
