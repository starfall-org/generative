package org.starfall.generative.integrations.generativeserver

import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.withTimeoutOrNull

internal fun validateGenerativeServerTcpEndpoint(endpoint: String) {
    parseTcpEndpoint(endpoint)
}

private fun parseTcpEndpoint(endpoint: String): URI {
    val uri = URI("tls://$endpoint")
    require(uri.host != null && uri.port in 1..65535 && uri.rawUserInfo == null &&
        uri.rawPath.isEmpty() && uri.rawQuery == null && uri.rawFragment == null) {
        "Expected a TCP host and port"
    }
    return uri
}

internal fun generativeServerTcpTransport(endpoint: String, identity: PairedIdentity): GenerativeServerWire {
    val address = parseTcpEndpoint(endpoint)
    val host = address.host.removeSurrounding("[", "]")
    val tls = pinnedTcpSocketFactory(identity.serverId)
    return GenerativeServerFramedTransport(identity) { TcpFrameConnection(host, address.port, tls) }
}

private class TcpFrameConnection(
    private val host: String,
    private val port: Int,
    private val factory: SSLSocketFactory,
) : GenerativeServerFrameConnection {
    private val socket = Socket()
    @Volatile private var tls: SSLSocket? = null

    override suspend fun send(message: String) = io {
        writeGenerativeServerFrame(connectedSocket().outputStream, message)
    }

    override suspend fun receive(): String = io {
        readGenerativeServerFrame(connectedSocket().inputStream)
    }

    private fun connectedSocket(): SSLSocket {
        tls?.let { return it }
        socket.connect(InetSocketAddress(host, port), 10_000)
        val secure = factory.createSocket(socket, host, port, true) as SSLSocket
        tls = secure
        if ("TLSv1.3" !in secure.supportedProtocols) throw SSLException("Generative Server TCP requires TLS 1.3")
        secure.enabledProtocols = arrayOf("TLSv1.3")
        secure.startHandshake()
        return secure
    }

    private suspend fun <T : Any> io(block: () -> T): T =
        withTimeoutOrNull(30_000) { cancellableFrameIO(::close, block) }
            ?: throw SocketTimeoutException("Generative Server TCP timed out")

    override fun close() {
        runCatching { socket.close() }
        runCatching { tls?.close() }
    }
}

private fun pinnedTcpSocketFactory(fingerprint: String): SSLSocketFactory {
    require(fingerprint.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid paired certificate fingerprint" }
    val expected = fingerprint.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    val trust = object : X509TrustManager {
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            val leaf = chain.firstOrNull() ?: throw CertificateException("Missing server certificate")
            val actual = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
            if (!MessageDigest.isEqual(expected, actual)) throw CertificateException("Generative Server certificate changed")
            leaf.checkValidity()
        }

        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) {
            throw CertificateException("Client certificates are unsupported")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
    return SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory
}
