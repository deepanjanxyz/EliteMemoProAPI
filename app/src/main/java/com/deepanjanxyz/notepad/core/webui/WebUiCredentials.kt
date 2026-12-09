package com.deepanjanxyz.notepad.core.webui

import android.content.Context
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The browser access settings: the port to listen on and the password that guards it.
 *
 * Only a salted PBKDF2 hash is stored, in the companion's private preferences. The password
 * itself is never kept and never travels back over IPC.
 */
class WebUiCredentials(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun port(): Int = prefs.getInt(KEY_PORT, DEFAULT_PORT)

    fun setPort(value: Int) {
        require(value in MIN_PORT..MAX_PORT) { "Port out of range." }
        prefs.edit().putInt(KEY_PORT, value).apply()
    }

    fun hasPassword(): Boolean = prefs.contains(KEY_HASH) && prefs.contains(KEY_SALT)

    fun setPassword(password: String) {
        require(password.length >= MIN_PASSWORD_LENGTH) { "The password is too short." }
        val salt = ByteArray(SALT_BYTES)
        SecureRandom().nextBytes(salt)
        prefs.edit()
            .putString(KEY_SALT, salt.toHex())
            .putString(KEY_HASH, derive(password, salt).toHex())
            .apply()
    }

    fun verify(password: String): Boolean {
        val salt = prefs.getString(KEY_SALT, null)?.fromHex() ?: return false
        val expected = prefs.getString(KEY_HASH, null)?.fromHex() ?: return false
        val actual = derive(password, salt)
        if (actual.size != expected.size) return false
        var difference = 0
        for (index in actual.indices) {
            difference = difference or (actual[index].toInt() xor expected[index].toInt())
        }
        return difference == 0
    }

    fun clearPassword() {
        prefs.edit().remove(KEY_HASH).remove(KEY_SALT).apply()
    }

    private fun derive(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
    }

    private fun ByteArray.toHex(): String = joinToString("") { byte -> "%02x".format(byte) }

    private fun String.fromHex(): ByteArray =
        chunked(2).map { pair -> pair.toInt(16).toByte() }.toByteArray()

    companion object {
        const val DEFAULT_PORT = 8477
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535
        const val MIN_PASSWORD_LENGTH = 8

        private const val PREFS_NAME = "web_ui"
        private const val KEY_PORT = "port"
        private const val KEY_HASH = "password_hash"
        private const val KEY_SALT = "password_salt"
        private const val ALGORITHM = "PBKDF2WithHmacSHA256"
        private const val ITERATIONS = 120_000
        private const val KEY_BITS = 256
        private const val SALT_BYTES = 16
    }
}
