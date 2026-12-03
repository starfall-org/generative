package org.starfall.generative.shared.helpers.networking

import okhttp3.Credentials
import okhttp3.OkHttpClient
import org.starfall.generative.shared.model.provider.ProviderConfiguration
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI

internal class ProviderProxy(val proxy: Proxy, val username: String?, val password: String)

internal fun ProviderConfiguration.proxyRoute(): ProviderProxy? {
    if (httpProxy.isEmpty() && socksProxy.isEmpty()) return null
    require(httpProxy.isEmpty() || socksProxy.isEmpty()) { "Select one provider proxy type." }
    val isHttp = httpProxy.isNotEmpty()
    val config = httpProxy.ifEmpty { socksProxy }
    val uri = config["url"]?.takeIf(String::isNotBlank)?.let(::URI)
    val schemes = if (isHttp) setOf("http") else setOf("socks", "socks5")
    require(uri == null || uri.scheme?.lowercase() in schemes) { "The provider proxy URL has an invalid scheme." }
    val host = uri?.host ?: config["host"]?.trim()
    val port = uri?.port?.takeIf { it >= 0 }
        ?: config["port"]?.let { requireNotNull(it.toIntOrNull()) { "The provider proxy port is invalid." } }
        ?: if (isHttp) 80 else 1080
    require(!host.isNullOrBlank() && port in 1..65535) { "The provider proxy address is invalid." }
    val username = (config["username"] ?: uri?.userInfo?.substringBefore(':'))?.takeIf(String::isNotBlank)
    val password = config["password"] ?: uri?.userInfo?.substringAfter(':', "").orEmpty()
    require(isHttp || (username == null && password.isEmpty())) {
        "Authenticated SOCKS5 is unavailable for this connection."
    }
    val address = if (isHttp) InetSocketAddress(host, port) else InetSocketAddress.createUnresolved(host, port)
    return ProviderProxy(Proxy(if (isHttp) Proxy.Type.HTTP else Proxy.Type.SOCKS, address), username, password)
}

internal fun OkHttpClient.withProviderProxy(route: ProviderProxy): OkHttpClient =
    newBuilder().proxy(route.proxy).apply {
        route.username?.let { username ->
            proxyAuthenticator { _, response ->
                if (response.request.header("Proxy-Authorization") != null) null
                else response.request.newBuilder()
                    .header("Proxy-Authorization", Credentials.basic(username, route.password)).build()
            }
        }
    }.build()
