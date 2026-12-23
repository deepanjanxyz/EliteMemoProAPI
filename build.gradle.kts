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
        // Built-in Kotlin instantiates the Kotlin plugin from this classpath, and that plugin
        // needs com.android.build.gradle.api.BaseVariant, which AGP 9.5.3 still ships inside
        // its own jar. It has to be on this classpath too, or the lookup runs in a classloader
        // that has the Kotlin plugin but not AGP, and the class comes back missing.
        classpath("com.android.tools.build:gradle:9.5.3")
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
        // Same R8 as the notes app: the one bundled with AGP does not always produce the
        // same dex from identical inputs, which is what reproducibility checks compare.
        classpath("com.android.tools:r8:9.6.1")
    }
}

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.5.0" apply false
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
