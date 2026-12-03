package org.starfall.generative

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.database.room.AppDatabase
import org.starfall.generative.database.room.entities.ServerConnectionEntity
import org.starfall.generative.database.repositories.ServerConnectionRepository
import org.starfall.generative.integrations.generativeserver.PairedIdentity
import org.starfall.generative.integrations.generativeserver.GenerativeServerTransport
import org.starfall.generative.integrations.opencode.OpenCodeCredentials
import org.starfall.generative.integrations.security.SecretCipher

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = LibraryTestApplication::class)
class ServerConnectionStorageTest {
    @Test fun sshConfigurationSurvivesReloadBeforePairing() = runBlocking {
        installTestAndroidKeyStore()
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        try {
            val endpoint = "ssh://user@host:22"
            val repository = ServerConnectionRepository(db)
            repository.saveUnpairedSsh("ssh", "Runtime", endpoint, "machine", allowLocalProviders = true, allowLocalMcpConnectors = true)

            val reloaded = ServerConnectionRepository(db)
            val pending = requireNotNull(reloaded.profile("ssh"))
            assertFalse(pending.isPaired)
            assertEquals("machine", pending.sshMachineId)
            assertEquals("", db.serverConnectionDao().get("ssh")?.encryptedSecret)
            assertTrue(runCatching { reloaded.connection("ssh") }.isFailure)

            val identity = PairedIdentity("client", "secret", "server")
            reloaded.completeSshSetup(pending, endpoint, "machine", identity)
            val paired = reloaded.connection("ssh")
            assertTrue(paired.profile.isPaired)
            assertTrue(paired.profile.allowLocalProviders)
            assertTrue(paired.profile.allowLocalMcpConnectors)
            assertEquals("Runtime", paired.profile.name)
            assertEquals(identity.clientId, paired.identity.clientId)
            assertEquals(identity.serverId, paired.identity.serverId)
            assertEquals(identity.secret, paired.identity.secret)
            assertTrue(SecretCipher.isEncrypted(requireNotNull(db.serverConnectionDao().get("ssh")).encryptedSecret))
        } finally { db.close() }
    }

    @Test fun selectionDoesNotAlterOtherIdentityOrCiphertext() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        try {
            val dao = db.serverConnectionDao()
            val first = ServerConnectionEntity("one", "First", "https://one.example", "pin-one", "client-one", "server-one", "keystore:v1:cipher-one", true)
            val second = ServerConnectionEntity("two", "Second", "https://two.example", "pin-two", "client-two", "server-two", "keystore:v1:cipher-two", false)
            dao.put(first); dao.put(second); dao.select("two")
            val ssh = ServerConnectionEntity("ssh", "SSH", "ssh://user@host:22", "", "client-ssh",
                "server-ssh", "keystore:v1:cipher-ssh", false, "ssh", "machine-id")
            dao.put(ssh)
            assertEquals("ssh", dao.get("ssh")?.transport)
            assertEquals("machine-id", dao.get("ssh")?.sshMachineId)
            assertEquals(first.copy(selected = false), dao.get("one"))
            assertEquals(second.copy(selected = true), dao.get("two"))
            // Re-pair replaces the stored identity and ciphertext in place, preserving the selection.
            val rotated = second.copy(clientId = "client-rotated", serverId = "server-rotated",
                pin = "pin-rotated", encryptedSecret = "keystore:v1:cipher-rotated")
            dao.put(rotated.copy(selected = true))
            assertEquals(rotated.copy(selected = true), dao.get("two"))
            assertFalse(dao.all().any { it.encryptedSecret == "keystore:v1:cipher-two" })
            dao.delete("one"); assertEquals(setOf(rotated.copy(selected = true), ssh), dao.all().toSet())
        } finally { db.close() }
    }
    @Test fun providerSourceIsSavedPerConnectionWithoutChangingIdentity() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        try {
            val dao = db.serverConnectionDao()
            val first = ServerConnectionEntity("one", "First", "https://one.example", "pin", "client", "server", "cipher", true)
            val second = first.copy(id = "two", selected = false)
            dao.put(first); dao.put(second)
            val repository = ServerConnectionRepository(db)
            repository.rename("one", "First", allowLocalProviders = true)
            assertEquals(first.copy(allowLocalProviders = true), dao.get("one"))
            assertEquals(second, dao.get("two"))
            repository.rename("one", "Renamed")
            assertTrue(requireNotNull(repository.profile("one")).allowLocalProviders)
            repository.rename("one", "Renamed", allowLocalProviders = false)
            assertFalse(requireNotNull(repository.profile("one")).allowLocalProviders)
        } finally { db.close() }
    }

    @Test fun migrationFrom21PreservesRuntimeProfiles() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "runtime-v21-${UUID.randomUUID()}"
        val path = "schemas/${AppDatabase::class.java.name}/21.json"
        val schemaFile = listOf(File(path), File("app/$path")).first { it.isFile }
        val schema = Json.parseToJsonElement(schemaFile.readText()).jsonObject.getValue("database").jsonObject
        val expected = ServerConnectionEntity("runtime", "Runtime", "ssh://user@host:22", "",
            "client", "server", "cipher", true, "ssh", "machine", allowLocalProviders = true)
        var room: AppDatabase? = null
        try {
            FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                    .callback(object : SupportSQLiteOpenHelper.Callback(21) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            schema.getValue("entities").jsonArray.forEach { element ->
                                val entity = element.jsonObject
                                val table = entity.getValue("tableName").jsonPrimitive.content
                                db.execSQL(entity.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                                entity["indices"]?.jsonArray?.forEach { index ->
                                    db.execSQL(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                                }
                            }
                            schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
                            db.execSQL("INSERT INTO server_connections (id, name, endpoint, pin, clientId, serverId, encryptedSecret, selected, transport, sshMachineId, allowLocalProviders) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                                arrayOf<Any?>(expected.id, expected.name, expected.endpoint, expected.pin, expected.clientId,
                                    expected.serverId, expected.encryptedSecret, 1, expected.transport, expected.sshMachineId, 1))
                        }
                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                            error("Fixture must be created at version 21")
                    }).build()
            ).use { assertEquals(21, it.writableDatabase.version) }
            val migrated = AppDatabase.persistentBuilder(context, name).build()
            room = migrated
            assertEquals(24, migrated.openHelper.writableDatabase.version)
            assertEquals(expected, migrated.serverConnectionDao().get(expected.id))
            val profile = requireNotNull(ServerConnectionRepository(migrated).profile(expected.id))
            assertFalse(profile.allowLocalMcpConnectors)
            assertEquals(GenerativeServerTransport.STDIO, profile.dataTransport)
        } finally {
            room?.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun changingTheDataTransportPreservesPairingAndPersistsTheTcpEndpoint() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        try {
            val dao = db.serverConnectionDao()
            val ssh = ServerConnectionEntity("ssh", "SSH", "ssh://user@host:22", "", "client", "server", "cipher",
                true, "ssh", "machine")
            val http = ServerConnectionEntity("http", "HTTP", "https://example.com/", "pin", "client", "server", "other-cipher", false)
            dao.put(ssh)
            dao.put(http)
            val repository = ServerConnectionRepository(db)
            assertEquals(GenerativeServerTransport.HTTP, repository.profile(http.id)?.dataTransport)
            repository.rename(ssh.id, ssh.name, dataTransport = GenerativeServerTransport.TCP, tcpEndpoint = "host:7090")
            repository.rename(http.id, http.name, dataTransport = GenerativeServerTransport.WS)
            assertTrue(requireNotNull(repository.profile(ssh.id)).credentialRevision > 0)
            assertEquals(ssh.copy(dataTransport = "tcp", tcpEndpoint = "host:7090"), dao.get(ssh.id))
            assertEquals(http.copy(dataTransport = "ws"), dao.get(http.id))
            val reloaded = ServerConnectionRepository(db)
            assertEquals(GenerativeServerTransport.WS, reloaded.profile(http.id)?.dataTransport)
            assertEquals(GenerativeServerTransport.TCP, reloaded.profile(ssh.id)?.dataTransport)
            assertEquals("host:7090", reloaded.profile(ssh.id)?.tcpEndpoint)
        } finally { db.close() }
    }

    @Test fun localMcpPreferenceIsIndependentAndPreservesCredentials() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        try {
            val dao = db.serverConnectionDao()
            val first = ServerConnectionEntity("one", "First", "https://one.example", "pin", "client", "server", "cipher", true)
            val second = first.copy(id = "two", selected = false, allowLocalProviders = true)
            val openCode = first.copy(id = "opencode", selected = false, transport = "opencode")
            dao.put(first); dao.put(second); dao.put(openCode)
            val repository = ServerConnectionRepository(db)
            assertFalse(requireNotNull(repository.profile("one")).allowLocalMcpConnectors)
            repository.rename("one", "First", allowLocalMcpConnectors = true)
            assertEquals(first.copy(allowLocalMcpConnectors = true), dao.get("one"))
            assertEquals(second, dao.get("two"))
            val reloaded = ServerConnectionRepository(db)
            assertTrue(requireNotNull(reloaded.profile("one")).allowLocalMcpConnectors)
            assertFalse(requireNotNull(reloaded.profile("one")).allowLocalProviders)
            reloaded.rename("one", "First", allowLocalProviders = true)
            assertTrue(requireNotNull(reloaded.profile("one")).allowLocalMcpConnectors)
            reloaded.rename("one", "First", allowLocalMcpConnectors = false)
            assertEquals(first.copy(allowLocalProviders = true), dao.get("one"))
            reloaded.rename("opencode", "First", allowLocalMcpConnectors = true)
            assertEquals(openCode, dao.get("opencode"))
        } finally { db.close() }
    }

    @Test fun openCodeCredentialsAreEncryptedAndEndpointIsPublic() = runBlocking {
        installTestAndroidKeyStore()
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        try {
            val repository = ServerConnectionRepository(db)
            repository.saveOpenCode("id", "OpenCode", "https://example.com/", OpenCodeCredentials("opencode", "private-token"))
            val row = requireNotNull(db.serverConnectionDao().get("id"))
            assertEquals("opencode", row.transport)
            assertEquals("https://example.com/", row.endpoint)
            assertTrue(SecretCipher.isEncrypted(row.encryptedSecret))
            assertFalse(row.encryptedSecret.contains("private-token"))
            assertEquals("private-token", repository.openCodeCredentials("id").password)
            assertFalse(repository.snapshot().single().toString().contains("private-token"))

            val revision = repository.snapshot().single().credentialRevision
            repository.select("id")
            repository.rename("id", "Renamed")
            assertEquals(revision, repository.snapshot().single().credentialRevision)
            repository.saveOpenCode("id", "Renamed", row.endpoint, OpenCodeCredentials("opencode", "replacement"))
            val updated = requireNotNull(repository.openCodeConnection("id"))
            assertTrue(updated.profile.selected)
            assertTrue(updated.profile.credentialRevision > revision)
            assertEquals("replacement", updated.credentials.password)
        } finally { db.close() }
    }

    @Test fun pointLookupsAndConcurrentEditsUseTheSameMemoryCatalog() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
        try {
            val dao = db.serverConnectionDao()
            val first = ServerConnectionEntity("one", "First", "https://one.example", "pin", "client", "server", "cipher", true)
            dao.put(first)
            dao.put(first.copy(id = "two", name = "Second", selected = false))
            val repository = ServerConnectionRepository(db)
            assertEquals("First", repository.snapshot().first().name)

            dao.put(first.copy(name = "External write"))
            assertEquals("First", repository.profile("one")?.name)

            listOf(
                async(Dispatchers.Default) { repository.select("two") },
                async(Dispatchers.Default) { repository.rename("one", "Renamed") },
            ).awaitAll()
            assertEquals(listOf("two"), repository.snapshot().filter { it.selected }.map { it.id })
            assertEquals(listOf("two"), dao.all().filter { it.selected }.map { it.id })
            assertEquals("Renamed", repository.profile("one")?.name)
            assertEquals("Renamed", dao.get("one")?.name)
        } finally { db.close() }
    }

}
