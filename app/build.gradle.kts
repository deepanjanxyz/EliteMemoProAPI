plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val trustedCallerCertificates = providers.gradleProperty("trustedCallerCertificates")
    .orElse(providers.environmentVariable("CORE_TRUSTED_CALLER_CERTIFICATES"))
    .orElse("")
    .get()
    .split(",")
    .map(String::trim)
    .filter(String::isNotEmpty)

val certificatePattern = Regex("(?:[0-9A-Fa-f]{2}:?){32}")
require(trustedCallerCertificates.all(certificatePattern::matches)) {
    "trustedCallerCertificates must be a comma-separated list of SHA-256 certificate fingerprints."
}

android {
    namespace = "com.deepanjanxyz.notepad.core"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.deepanjanxyz.notepad.core"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField(
            "String",
            "TRUSTED_CALLER_CERTIFICATES",
            "\"${trustedCallerCertificates.joinToString(",")}\""
        )
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":providers"))
    implementation(project(":data"))
    implementation(project(":ipc-contract"))

    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.core:core-ktx:1.19.1")

    testImplementation("junit:junit:4.13.2")
}
