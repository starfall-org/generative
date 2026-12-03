package org.starfall.generative

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.starfall.generative.integrations.remote.ensureManagedIdentityPermissions
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission

@RunWith(RobolectricTestRunner::class)
class RemoteIdentityPermissionsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun legacyWriteOnlyPrivateKeyBecomesOwnerReadableAndWritable() {
        val directory = File(context.filesDir, "remote-machines/identities").apply { mkdirs() }
        val key = File.createTempFile("private-", "", directory)
        try {
            key.writeText("key data")
            Files.setPosixFilePermissions(key.toPath(), setOf(PosixFilePermission.OWNER_WRITE))
            ensureManagedIdentityPermissions(context.filesDir, key)

            assertEquals(setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                Files.getPosixFilePermissions(key.toPath()))
            assertEquals("key data", key.readText())
        } finally {
            key.delete()
        }
    }

    @Test
    fun arbitraryPrivateKeyOutsideAppIdentityDirectoryIsUntouched() {
        val key = File.createTempFile("external-", "", context.cacheDir)
        try {
            Files.setPosixFilePermissions(key.toPath(), setOf(PosixFilePermission.OWNER_READ))
            ensureManagedIdentityPermissions(context.filesDir, key)
            assertEquals(setOf(PosixFilePermission.OWNER_READ), Files.getPosixFilePermissions(key.toPath()))
        } finally {
            key.delete()
        }
    }
}
