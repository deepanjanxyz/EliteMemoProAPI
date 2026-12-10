package com.deepanjanxyz.notepad.core

import android.app.Application
import com.deepanjanxyz.notepad.core.ipc.BridgeSessionRegistry
import com.deepanjanxyz.notepad.core.ipc.CallerCertificateVerifier
import com.deepanjanxyz.notepad.core.ipc.ReleaseInstaller
import com.deepanjanxyz.notepad.core.webui.WebNoteStore
import com.deepanjanxyz.notepad.core.webui.WebUiAssets
import com.deepanjanxyz.notepad.core.webui.WebUiCredentials
import com.deepanjanxyz.notepad.core.webui.WebUiServer
import com.deepanjanxyz.notepad.core.webui.WebUiWriteBridge
import com.deepanjanxyz.notepad.core.webui.WebUiTls

class CoreApplication : Application() {
    val container: CoreContainer by lazy { CoreContainer(this) }
}

class CoreContainer(application: Application) {
    val callerCertificateVerifier = CallerCertificateVerifier(application)
    val bridgeSessions = BridgeSessionRegistry()
    val releaseInstaller = ReleaseInstaller(application)
    val webNotes = WebNoteStore()
    val webCredentials = WebUiCredentials(application)
    val webTls = WebUiTls(application)
    val webAssets = WebUiAssets()
    val webWrites = WebUiWriteBridge()
    val webServer = WebUiServer(application, webNotes, webCredentials, webTls, webAssets, webWrites)
}
