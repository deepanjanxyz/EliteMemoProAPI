package com.deepanjanxyz.notepad.core.ipc;

interface ICoreCallback {
    void onNetworkResponse(
        String requestId,
        int statusCode,
        String headersJson,
        in byte[] body
    );
    void onError(String requestId, int errorCode, String message);
}
