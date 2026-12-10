package com.deepanjanxyz.notepad.core.webui

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

/**
 * The TLS material for the browser view.
 *
 * A phone on a LAN has no domain name, so no public CA can issue a certificate for it. This
 * creates a self-signed certificate once per installation, keeps the key in the app's private
 * storage, and exposes its SHA-256 fingerprint so the user can compare it in the browser before
 * trusting it.
 */
class WebUiTls(context: Context) {
    private val appContext = context.applicationContext
    private val keyStoreFile = File(appContext.filesDir, KEYSTORE_FILE)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun sslContext(): SSLContext {
        val store = keyStore()
        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        factory.init(store, password().toCharArray())
        return SSLContext.getInstance("TLS").apply {
            init(factory.keyManagers, null, SecureRandom())
        }
    }

    /** The certificate itself, so the laptop can install it as a trusted root. */
    @Synchronized
    fun certificateDer(): ByteArray =
        keyStore().getCertificate(ALIAS)?.encoded ?: ByteArray(0)

    @Synchronized
    fun fingerprint(): String {
        val certificate = keyStore().getCertificate(ALIAS) ?: return ""
        val digest = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
        return digest.joinToString(":") { byte -> "%02X".format(byte) }
    }

    private fun keyStore(): KeyStore {
        val password = password().toCharArray()
        val store = KeyStore.getInstance(KEYSTORE_TYPE)
        if (keyStoreFile.exists()) {
            keyStoreFile.inputStream().use { store.load(it, password) }
            val issuedFor = prefs.getString(KEY_ADDRESS, null)
            if (store.containsAlias(ALIAS) && issuedFor == localAddress()) return store
            keyStoreFile.delete()
            store.load(null, null)
        }
        store.load(null, null)
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(KEY_SIZE, SecureRandom())
        val keyPair = generator.generateKeyPair()
        val now = System.currentTimeMillis()
        val subject = X500Name("CN=Elite Memo Pro API")
        val builder = JcaX509v3CertificateBuilder(
            subject,
            BigInteger.valueOf(now),
            Date(now),
            Date(now + TimeUnit.DAYS.toMillis(VALIDITY_DAYS)),
            subject,
            keyPair.public
        )
        // Browsers reject a self-signed certificate for an IP address unless the address is a
        // subject alternative name, and offer no way past the warning when it is missing.
        val address = localAddress()
        if (address.isNotEmpty()) {
            builder.addExtension(
                Extension.subjectAlternativeName,
                false,
                GeneralNames(GeneralName(GeneralName.iPAddress, address))
            )
        }
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
        val certificate = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        store.setKeyEntry(ALIAS, keyPair.private, password, arrayOf(certificate))
        prefs.edit().putString(KEY_ADDRESS, localAddress()).apply()
        FileOutputStream(keyStoreFile).use { store.store(it, password) }
        return store
    }

    private fun localAddress(): String = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }
            ?.hostAddress
            .orEmpty()
    } catch (exception: Exception) {
        ""
    }

    private fun password(): String {
        val existing = prefs.getString(KEY_PASSWORD, null)
        if (existing != null) return existing
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_PASSWORD, generated).apply()
        return generated
    }

    private companion object {
        const val KEYSTORE_FILE = "web_ui_tls.p12"
        const val KEYSTORE_TYPE = "PKCS12"
        const val ALIAS = "web-ui"
        const val PREFS_NAME = "web_ui_tls"
        const val KEY_PASSWORD = "keystore_password"
        const val KEY_ADDRESS = "issued_for_address"
        const val KEY_SIZE = 2048
        const val VALIDITY_DAYS = 3_650L
    }
}
