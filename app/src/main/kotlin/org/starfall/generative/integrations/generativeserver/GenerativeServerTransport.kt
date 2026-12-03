package org.starfall.generative.integrations.generativeserver

enum class GenerativeServerTransport(val id: String, val label: String, val pairingProtocol: String) {
    STDIO("stdio", "stdio", "ssh"),
    TCP("tcp", "TCP", "ssh"),
    WS("ws", "WS", "http"),
    HTTP("http", "HTTP", "http");

    companion object {
        internal fun fromStorage(pairingProtocol: String, id: String): GenerativeServerTransport? =
            if (id.isEmpty()) {
                when (pairingProtocol) {
                    "ssh" -> STDIO
                    "http" -> HTTP
                    else -> null
                }
            } else {
                entries.firstOrNull { it.id == id && it.pairingProtocol == pairingProtocol }
            }
    }
}
