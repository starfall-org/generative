package org.starfall.generative.features.serverconnection.model

import org.starfall.generative.integrations.generativeserver.GenerativeServerTransport

internal class ServerConnectionDraft(
    val name: String,
    val transport: String,
    val invitation: String,
    val sshMachineId: String,
    val endpoint: String,
    val username: String,
    val password: String,
    val authUrl: String,
    val allowLocalProviders: Boolean,
    val allowLocalMcpConnectors: Boolean = false,
    val dataTransport: GenerativeServerTransport? = null,
    val tcpEndpoint: String = "",
)

internal enum class SshSetupStatus { RUNNING, INSTALL_FAILED, PAIRING_FAILED }
