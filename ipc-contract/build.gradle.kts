plugins {
    id("notepad.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.deepanjanxyz.notepad.core.ipc"

    buildFeatures {
        aidl = true
    }
}
