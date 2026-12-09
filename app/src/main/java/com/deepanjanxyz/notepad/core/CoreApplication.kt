package com.deepanjanxyz.notepad.core

import android.app.Application
import com.deepanjanxyz.notepad.core.ipc.BridgeSessionRegistry
import com.deepanjanxyz.notepad.core.ipc.CallerCertificateVerifier

class CoreApplication : Application() {
    val container: CoreContainer by lazy { CoreContainer(this) }
}

class CoreContainer(application: Application) {
    val callerCertificateVerifier = CallerCertificateVerifier(application)
    val bridgeSessions = BridgeSessionRegistry()
}
