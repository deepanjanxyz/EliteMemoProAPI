import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// AGP 9 carries its own Kotlin plugin, and the copy it bundles cannot build the Android
// target against AGP 9 - it still asks for com.android.build.gradle.api.BaseVariant, which
// AGP 9 removed. Putting a newer KGP on the buildscript classpath is how AGP's built-in
// Kotlin is moved forward; the same block exists in the notes app for the same reason.
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
        // Same R8 as the notes app: the one bundled with AGP does not always produce the
        // same dex from identical inputs, which is what reproducibility checks compare.
        classpath("com.android.tools:r8:9.6.1")
    }
}


plugins {
    id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}

subprojects {
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*>>().configureEach {
        compilerOptions {
            allWarningsAsErrors.set(true)
        }
    }
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        compilerOptions.jvmTarget.set(JvmTarget.JVM_21)
    }
}
