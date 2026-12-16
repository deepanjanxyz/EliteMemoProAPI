import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// AGP's built-in Kotlin support is written against the Kotlin plugin it ships with. Forcing a
// newer one on the classpath made AGP's own Kotlin setup fail with BaseVariant, so the only
// thing pinned here is R8.
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // AGP 9 compiles Kotlin itself and picks the Kotlin plugin up from this classpath.
        // Anything older than 2.2.10 still asks for BaseVariant, which AGP 9 removed, so the
        // version is stated rather than left to whatever AGP carries.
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
        compilerOptions.jvmTarget.set(JvmTarget.JVM_25)
    }
}
