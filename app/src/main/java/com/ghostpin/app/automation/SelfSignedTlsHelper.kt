package com.ghostpin.app.automation

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket

data class TlsMaterial(
    val sslContext: SSLContext,
    val sha256Fingerprint: String,
    val certificate: X509Certificate
)

/**
 * Pure-JDK self-signed X.509v3 RSA-2048 certificate generator + TLS reverse proxy.
 * Lets LocalApiServer serve HTTPS over LAN with zero third-party crypto dependencies
 * and exposes the certificate's SHA-256 fingerprint for client pinning.
 */
object SelfSignedTlsHelper {

    fun loadOrCreateTlsMaterial(context: Context): TlsMaterial {
        val dir = File(context.filesDir, "tls").apply { mkdirs() }
        val keyFile = File(dir, "server.pk8")
        val certFile = File(dir, "server.der")

        val (privateKey, cert) = if (keyFile.exists() && certFile.exists()) {
            runCatching {
                val kf = KeyFactory.getInstance("RSA")
                val pk = kf.generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                val cf = CertificateFactory.getInstance("X.509")
                val c = cf.generateCertificate(ByteArrayInputStream(certFile.readBytes())) as X509Certificate
                c.checkValidity()
                pk to c
            }.getOrElse { generateAndSave(keyFile, certFile) }
        } else {
            generateAndSave(keyFile, certFile)
        }

        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("ghostpin", privateKey, CharArray(0), arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, CharArray(0))
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, SecureRandom())
        }
        val fp = sha256Fingerprint(cert.encoded)
        return TlsMaterial(sslContext, fp, cert)
    }

    private fun generateAndSave(keyFile: File, certFile: File): Pair<PrivateKey, X509Certificate> {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }
        val pair = kpg.generateKeyPair()
        val certDer = buildSelfSignedX509Der(pair.public.encoded, pair.private, "CN=GhostPin Local API")
        val cf = CertificateFactory.getInstance("X.509")
        val cert = cf.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        keyFile.writeBytes(pair.private.encoded)
        certFile.writeBytes(certDer)
        return pair.private to cert
    }

    fun sha256Fingerprint(derBytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(derBytes)
        return digest.joinToString(":") { String.format(Locale.US, "%02X", it) }
    }

    /** Minimal DER ASN.1 X.509v3 self-signed certificate signed with SHA256withRSA. */
    internal fun buildSelfSignedX509Der(
        subjectPublicKeyInfoDer: ByteArray,
        privateKey: PrivateKey,
        commonName: String
    ): ByteArray {
        val cnValue = commonName.removePrefix("CN=")
        val serial = BigInteger(63, SecureRandom()).abs().add(BigInteger.ONE)
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 24L * 60L * 60L * 1000L)
        val notAfter = Date(now + 3L * 365L * 24L * 60L * 60L * 1000L)

        // OID 1.2.840.113549.1.1.11 (sha256WithRSAEncryption)
        val sigAlgId = derSeq(
            derOid(byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)),
            byteArrayOf(0x05, 0x00) // NULL
        )

        // OID 2.5.4.3 (commonName)
        val name = derSeq(
            derSet(
                derSeq(
                    derOid(byteArrayOf(0x55, 0x04, 0x03)),
                    derUtf8String(cnValue)
                )
            )
        )

        val version = derContextExplicit(0, derInteger(BigInteger.valueOf(2))) // v3
        val validity = derSeq(derUtcTime(notBefore), derUtcTime(notAfter))
        val tbsCert = derSeq(
            version,
            derInteger(serial),
            sigAlgId,
            name,
            validity,
            name,
            subjectPublicKeyInfoDer
        )

        val sigBytes = Signature.getInstance("SHA256withRSA").run {
            initSign(privateKey)
            update(tbsCert)
            sign()
        }

        return derSeq(
            tbsCert,
            sigAlgId,
            derBitString(sigBytes)
        )
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 128 -> out.write(len)
            len < 256 -> { out.write(0x81); out.write(len) }
            len < 65536 -> { out.write(0x82); out.write(len shr 8); out.write(len and 0xFF) }
            else -> {
                out.write(0x83)
                out.write((len shr 16) and 0xFF)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun derSeq(vararg parts: ByteArray): ByteArray = derTlv(0x30, concat(*parts))
    private fun derSet(vararg parts: ByteArray): ByteArray = derTlv(0x31, concat(*parts))
    private fun derOid(bytes: ByteArray): ByteArray = derTlv(0x06, bytes)
    private fun derUtf8String(s: String): ByteArray = derTlv(0x0C, s.toByteArray(StandardCharsets.UTF_8))
    private fun derInteger(v: BigInteger): ByteArray = derTlv(0x02, v.toByteArray())
    private fun derBitString(bytes: ByteArray): ByteArray = derTlv(0x03, concat(byteArrayOf(0x00), bytes))
    private fun derContextExplicit(tagNo: Int, inner: ByteArray): ByteArray = derTlv(0xA0 or tagNo, inner)

    private fun derUtcTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTlv(0x17, fmt.format(date).toByteArray(StandardCharsets.US_ASCII))
    }

    private fun concat(vararg arrays: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        arrays.forEach { out.write(it) }
        return out.toByteArray()
    }
}

/**
 * Lightweight TLS termination proxy accepting HTTPS/WSS on [listenHost]:[listenPort]
 * and relaying decrypted TCP streams directly to Ktor CIO on 127.0.0.1:[backendPort].
 */
class TlsReverseProxy(
    private val sslContext: SSLContext,
    private val listenHost: String,
    private val listenPort: Int,
    private val backendPort: Int
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: SSLServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val factory = sslContext.serverSocketFactory
        val ss = factory.createServerSocket(listenPort, 32, InetAddress.getByName(listenHost)) as SSLServerSocket
        ss.reuseAddress = true
        serverSocket = ss

        pool.execute {
            while (running.get()) {
                val clientSock = runCatching { ss.accept() }.getOrNull() ?: break
                pool.execute { handleClient(clientSock) }
            }
        }
    }

    private fun handleClient(clientSock: Socket) {
        runCatching {
            val backendSock = Socket("127.0.0.1", backendPort)
            clientSock.soTimeout = 60_000
            backendSock.soTimeout = 60_000
            pool.execute { pipe(clientSock.getInputStream(), backendSock.getOutputStream(), backendSock) }
            pipe(backendSock.getInputStream(), clientSock.getOutputStream(), clientSock)
        }.onFailure {
            runCatching { clientSock.close() }
        }
    }

    private fun pipe(input: InputStream, output: OutputStream, toClose: Socket) {
        try {
            val buf = ByteArray(8192)
            while (running.get()) {
                val n = input.read(buf)
                if (n <= 0) break
                output.write(buf, 0, n)
                output.flush()
            }
        } catch (_: Exception) {
        } finally {
            runCatching { toClose.close() }
        }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        pool.shutdownNow()
    }
}
