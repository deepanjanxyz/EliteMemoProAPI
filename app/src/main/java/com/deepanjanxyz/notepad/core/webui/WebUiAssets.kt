package com.deepanjanxyz.notepad.core.webui

import android.util.Base64
import org.json.JSONException
import org.json.JSONObject

/**
 * The web UI files, as pushed by Elite Memo Pro.
 *
 * The companion never ships a page of its own: it holds whatever bundle the app last sent and
 * serves it. That is what keeps this app frozen while the UI keeps changing.
 */
class WebUiAssets {
    private val lock = Any()
    private var files: Map<String, ByteArray> = emptyMap()

    val count: Int
        get() = synchronized(lock) { files.size }

    fun load(bundleJson: String) {
        val bundle = try {
            JSONObject(bundleJson)
        } catch (exception: JSONException) {
            return
        }
        val parsed = mutableMapOf<String, ByteArray>()
        val keys = bundle.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val content = bundle.optString(key)
            if (content.isEmpty()) continue
            // Binary files (the WebAssembly module) travel base64 encoded and are decoded here.
            val path = if (key.endsWith(BASE64_SUFFIX)) {
                normalize(key.removeSuffix(BASE64_SUFFIX))
            } else {
                normalize(key)
            }
            if (path.isEmpty()) continue
            parsed[path] = if (key.endsWith(BASE64_SUFFIX)) {
                Base64.decode(content, Base64.DEFAULT)
            } else {
                content.toByteArray(Charsets.UTF_8)
            }
        }
        synchronized(lock) { files = parsed }
    }

    fun get(path: String): ByteArray? = synchronized(lock) { files[normalize(path)] }

    fun has(path: String): Boolean = synchronized(lock) { files.containsKey(normalize(path)) }

    fun clear() {
        synchronized(lock) { files = emptyMap() }
    }

    /** Strips a leading slash and any traversal, so a request can only name a bundled file. */
    private fun normalize(path: String): String {
        val trimmed = path.trim().trimStart('/')
        if (trimmed.contains("..")) return ""
        return trimmed.ifEmpty { INDEX }
    }

    companion object {
        const val INDEX = "index.html"
        const val BASE64_SUFFIX = ".b64"
    }
}
