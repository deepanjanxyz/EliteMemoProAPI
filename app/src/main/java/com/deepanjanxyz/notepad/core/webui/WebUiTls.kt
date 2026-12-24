package com.deepanjanxyz.notepad.core.webui

import android.content.Context
import android.content.Intent
import android.security.KeyChain
import android.util.Base64
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

/**
 * TLS and local Root CA management for the browser workspace.
 *
 * Maintains a persistent private Root CA (trusted once per device) and dynamically issues a
 * properly constrained leaf server certificate signed by that CA for the current LAN IPv4
 * address, `127.0.0.1`, and `localhost`. Because the CA remains stable across IP changes,
 * Android, Windows, and Linux clients do not lose trust when Wi-Fi reassigns a DHCP address.
 */
class WebUiTls(context: Context) {
    private val appContext = context.applicationContext
    private val caStoreFile = File(appContext.filesDir, CA_KEYSTORE_FILE)
    private val serverStoreFile = File(appContext.filesDir, SERVER_KEYSTORE_FILE)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun sslContext(): SSLContext {
        val store = serverKeyStore()
        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        factory.init(store, password().toCharArray())
        return SSLContext.getInstance("TLS").apply {
            init(factory.keyManagers, null, SecureRandom())
        }
    }

    /** Loads or reissues the leaf certificate for the current address. */
    @Synchronized
    fun serverKeyStore(): KeyStore {
        val storePassword = password().toCharArray()
        val currentIp = localAddress()
        val now = System.currentTimeMillis()
        val (caKeyPair, caCert) = loadOrCreateCa(storePassword, now)
        if (serverStoreFile.exists()) {
            val existing = KeyStore.getInstance(KEYSTORE_TYPE)
            serverStoreFile.inputStream().use { existing.load(it, storePassword) }
            val issuedFor = prefs.getString(KEY_ADDRESS, null)
            val leaf = existing.getCertificate(SERVER_ALIAS) as? X509Certificate
            val chain = existing.getCertificateChain(SERVER_ALIAS)
            if (leaf != null && issuedFor == currentIp && isCertValid(leaf, now) &&
                leaf.basicConstraints == -1 && chain?.size == 2 && chain[1] == caCert &&
                leaf.issuerX500Principal == caCert.subjectX500Principal &&
                runCatching { leaf.verify(caCert.publicKey) }.isSuccess
            ) {
                return existing
            }
            serverStoreFile.delete()
        }

        val leafKeyPair = generateKeyPair()
        val extUtils = JcaX509ExtensionUtils()
        val leafSubject = X500Name("CN=Elite Memo Pro API")
        val notBefore = Date(now - TimeUnit.MINUTES.toMillis(5))
        val notAfter = Date(now + TimeUnit.DAYS.toMillis(LEAF_VALIDITY_DAYS))
        val builder = JcaX509v3CertificateBuilder(
            X500Name(caCert.subjectX500Principal.name),
            BigInteger(128, SecureRandom()),
            notBefore,
            notAfter,
            leafSubject,
            leafKeyPair.public
        )
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        builder.addExtension(
            Extension.keyUsage,
            true,
            KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment)
        )
        builder.addExtension(
            Extension.extendedKeyUsage,
            false,
            ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth)
        )
        builder.addExtension(
            Extension.subjectKeyIdentifier,
            false,
            extUtils.createSubjectKeyIdentifier(leafKeyPair.public)
        )
        builder.addExtension(
            Extension.authorityKeyIdentifier,
            false,
            extUtils.createAuthorityKeyIdentifier(caCert)
        )
        val sans = buildList {
            if (currentIp.isNotEmpty()) add(GeneralName(GeneralName.iPAddress, currentIp))
            add(GeneralName(GeneralName.iPAddress, "127.0.0.1"))
            add(GeneralName(GeneralName.dNSName, "localhost"))
        }
        builder.addExtension(
            Extension.subjectAlternativeName,
            false,
            GeneralNames(sans.toTypedArray())
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(caKeyPair.private)
        val leafCert = JcaX509CertificateConverter().getCertificate(builder.build(signer))

        val store = KeyStore.getInstance(KEYSTORE_TYPE)
        store.load(null, null)
        store.setKeyEntry(
            SERVER_ALIAS,
            leafKeyPair.private,
            storePassword,
            arrayOf(leafCert, caCert)
        )
        FileOutputStream(serverStoreFile).use { store.store(it, storePassword) }
        prefs.edit().putString(KEY_ADDRESS, currentIp).apply()
        return store
    }

    /** The Root CA certificate in DER format for Android/Windows/macOS trust installation. */
    @Synchronized
    fun certificateDer(): ByteArray =
        loadOrCreateCa(password().toCharArray(), System.currentTimeMillis()).second.encoded

    /** The Root CA certificate in PEM format for Linux/curl/certutil import. */
    @Synchronized
    fun certificatePem(): String {
        val encoded = Base64.encodeToString(certificateDer(), Base64.NO_WRAP)
        val lines = encoded.chunked(PEM_LINE_LENGTH).joinToString("\n")
        return "-----BEGIN CERTIFICATE-----\n$lines\n-----END CERTIFICATE-----\n"
    }

    /** SHA-256 fingerprint of the persistent Root CA certificate. */
    @Synchronized
    fun fingerprint(): String {
        val der = certificateDer()
        val digest = MessageDigest.getInstance("SHA-256").digest(der)
        return digest.joinToString(":") { byte -> "%02X".format(byte) }
    }

    /** Live status metadata for UI and `/api/cert/status`. */
    @Synchronized
    fun status(httpsActive: Boolean): CertificateStatusDto {
        val now = System.currentTimeMillis()
        val (_, caCert) = loadOrCreateCa(password().toCharArray(), now)
        val leaf = runCatching {
            serverKeyStore().getCertificate(SERVER_ALIAS) as? X509Certificate
        }.getOrNull()
        val sanList = leaf?.subjectAlternativeNames.orEmpty().mapNotNull { entry ->
            entry.getOrNull(1)?.toString()
        }
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val target = leaf ?: caCert
        return CertificateStatusDto(
            httpsActive = httpsActive,
            fingerprint = fingerprint(),
            subject = target.subjectX500Principal.name,
            issuer = target.issuerX500Principal.name,
            notBefore = iso.format(target.notBefore),
            notAfter = iso.format(target.notAfter),
            sanAddresses = sanList,
            isCaValid = isCertValid(caCert, now),
            ipAddress = localAddress()
        )
    }

    /**
     * Supported Android certificate installation intent using [KeyChain.createInstallIntent].
     * Must be launched from a visible Activity.
     */
    /**
     * Explicitly regenerates the persistent Root CA and server leaf certificate.
     * Normally the existing CA is reused until it expires.
     */
    @Synchronized
    fun renewCertificate(httpsActive: Boolean): CertificateStatusDto {
        if (caStoreFile.exists()) caStoreFile.delete()
        if (serverStoreFile.exists()) serverStoreFile.delete()
        val now = System.currentTimeMillis()
        loadOrCreateCa(password().toCharArray(), now)
        serverKeyStore()
        return status(httpsActive)
    }

    @Synchronized
    fun createInstallIntent(): Intent = KeyChain.createInstallIntent().apply {
        putExtra(KeyChain.EXTRA_CERTIFICATE, certificateDer())
        putExtra(KeyChain.EXTRA_NAME, CA_DISPLAY_NAME)
    }

    private fun loadOrCreateCa(
        storePassword: CharArray,
        now: Long
    ): Pair<KeyPair, X509Certificate> {
        if (caStoreFile.exists()) {
            val store = KeyStore.getInstance(KEYSTORE_TYPE)
            caStoreFile.inputStream().use { store.load(it, storePassword) }
            val cert = store.getCertificate(CA_ALIAS) as? X509Certificate
            val key = store.getKey(CA_ALIAS, storePassword) as? PrivateKey
            if (cert != null && key != null && isCertValid(cert, now)) {
                return KeyPair(cert.publicKey, key) to cert
            }
            caStoreFile.delete()
            serverStoreFile.delete()
        }

        val keyPair = generateKeyPair()
        val extUtils = JcaX509ExtensionUtils()
        val subject = X500Name("CN=$CA_DISPLAY_NAME")
        val notBefore = Date(now - TimeUnit.MINUTES.toMillis(5))
        val notAfter = Date(now + TimeUnit.DAYS.toMillis(CA_VALIDITY_DAYS))
        val builder = JcaX509v3CertificateBuilder(
            subject,
            BigInteger(128, SecureRandom()),
            notBefore,
            notAfter,
            subject,
            keyPair.public
        )
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
        builder.addExtension(
            Extension.keyUsage,
            true,
            KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign)
        )
        builder.addExtension(
            Extension.subjectKeyIdentifier,
            false,
            extUtils.createSubjectKeyIdentifier(keyPair.public)
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
        val caCert = JcaX509CertificateConverter().getCertificate(builder.build(signer))

        val store = KeyStore.getInstance(KEYSTORE_TYPE)
        store.load(null, null)
        store.setKeyEntry(CA_ALIAS, keyPair.private, storePassword, arrayOf(caCert))
        FileOutputStream(caStoreFile).use { store.store(it, storePassword) }
        return keyPair to caCert
    }

    private fun isCertValid(cert: X509Certificate, nowMs: Long): Boolean {
        val marginMs = TimeUnit.HOURS.toMillis(1)
        return cert.notBefore.time <= nowMs && cert.notAfter.time > (nowMs + marginMs)
    }

    private fun generateKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(KEY_SIZE, SecureRandom())
        return generator.generateKeyPair()
    }

    fun localAddress(): String = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }
            ?.hostAddress
            .orEmpty()
    } catch (_: Exception) {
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
        const val CA_KEYSTORE_FILE = "web_ui_ca.p12"
        const val SERVER_KEYSTORE_FILE = "web_ui_tls.p12"
        const val KEYSTORE_TYPE = "PKCS12"
        const val CA_ALIAS = "web-ui-ca"
        const val SERVER_ALIAS = "web-ui"
        const val CA_DISPLAY_NAME = "Elite Memo Pro Local CA"
        const val PREFS_NAME = "web_ui_tls"
        const val KEY_PASSWORD = "keystore_password"
        const val KEY_ADDRESS = "issued_for_address"
        const val KEY_SIZE = 2048
        const val CA_VALIDITY_DAYS = 3_650L
        const val LEAF_VALIDITY_DAYS = 397L
        const val PEM_LINE_LENGTH = 64
    }
}
