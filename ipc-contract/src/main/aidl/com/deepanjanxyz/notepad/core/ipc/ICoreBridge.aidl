package com.deepanjanxyz.notepad.core.ipc;

import com.deepanjanxyz.notepad.core.ipc.ICoreCallback;

interface ICoreBridge {
    const int ERROR_NOT_APPROVED = 1;
    const int ERROR_NOT_CONFIGURED = 2;
    const int ERROR_PROVIDER = 3;

    int getProtocolVersion();
    void generateText(String requestId, String prompt, ICoreCallback callback);
}
