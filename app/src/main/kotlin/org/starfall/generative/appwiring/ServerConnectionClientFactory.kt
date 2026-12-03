package org.starfall.generative.appwiring

import org.starfall.generative.database.repositories.ServerConnectionRepository
import org.starfall.generative.integrations.remote.RemoteMachineService
import org.starfall.generative.integrations.generativeserver.GenerativeServerClient
import org.starfall.generative.integrations.generativeserver.GenerativeServerHttpTransport
import org.starfall.generative.integrations.generativeserver.GenerativeServerSshTransport
import org.starfall.generative.integrations.generativeserver.GenerativeServerTransport
import org.starfall.generative.integrations.generativeserver.generativeServerTcpTransport
import org.starfall.generative.integrations.generativeserver.generativeServerWebSocketTransport

/** Combines stored credentials with the transport supplied by the application. */
class ServerConnectionClientFactory(
    private val repository: ServerConnectionRepository,
    private val remote: RemoteMachineService,
) {
    suspend fun create(id: String): GenerativeServerClient {
        val connection = repository.connection(id)
        val profile = connection.profile
        val wire = when (profile.dataTransport) {
            GenerativeServerTransport.HTTP -> GenerativeServerHttpTransport(profile.endpoint, profile.pin)
            GenerativeServerTransport.STDIO -> GenerativeServerSshTransport(remote, profile.sshMachineId, connection.identity)
            GenerativeServerTransport.TCP -> generativeServerTcpTransport(profile.tcpEndpoint, connection.identity)
            GenerativeServerTransport.WS -> generativeServerWebSocketTransport(profile.endpoint, profile.pin, connection.identity)
            null -> error("Unsupported server transport")
        }
        return GenerativeServerClient(wire, connection.identity)
    }
}
