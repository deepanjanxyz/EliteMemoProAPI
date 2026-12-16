pluginManagement {
    repositories {
        // The Kotlin plugin marker (org.jetbrains.kotlin.jvm.gradle.plugin) is published to
        // the plugin portal, not to Google or Maven Central, and an included build resolves
        // its own plugins against these repositories.
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "build-logic"
include(":convention")
