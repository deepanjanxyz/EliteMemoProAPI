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
        // Same R8 as the notes app: the one bundled with AGP does not always produce the
        // same dex from identical inputs, which is what reproducibility checks compare.
        classpath("com.android.tools:r8:9.6.1")
    }
}


plugins {
    id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false
    id("org.jetbrains.kotlin.android") version "2.5.0" apply false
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
