plugins {
    `java-gradle-plugin`
    kotlin("jvm") version "2.5.0"
}

group = "com.deepanjanxyz.notepad.buildlogic"

java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_25)
    }
}

dependencies {
    // compileOnly, not implementation: the Kotlin DSL distribution drags a Kotlin Gradle
    // plugin of its own onto the plugin classpath, and that copy is what fails to build the
    // Android target against AGP 9. The notes app builds the same way.
    compileOnly(gradleKotlinDsl())
    implementation("com.android.tools.build:gradle:9.5.3")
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
