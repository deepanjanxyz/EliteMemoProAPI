package com.deepanjanxyz.notepad.core.ipc;

interface ICoreCallback {
    void onComplete(String requestId, String response);
    void onError(String requestId, int errorCode, String message);
}
