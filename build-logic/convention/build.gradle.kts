plugins {
    `java-gradle-plugin`
    kotlin("jvm") version "2.5.0"
}

group = "com.deepanjanxyz.notepad.buildlogic"

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

dependencies {
    implementation(gradleKotlinDsl())
    implementation("com.android.tools.build:gradle:9.5.3")
    // AGP pulls a Kotlin Gradle plugin of its own, and an older one cannot build the Android
    // target against AGP 9 (it still asks for BaseVariant, which AGP 9 removed). Pin the
    // version the rest of the build uses so the plugin classpath has only this one.
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
}

gradlePlugin {
    plugins {
        register("androidLibrary") {
            id = "notepad.android.library"
            implementationClass = "NotepadAndroidLibraryPlugin"
        }
        register("androidApplication") {
            id = "notepad.android.application"
            implementationClass = "NotepadAndroidApplicationPlugin"
        }
    }
}
