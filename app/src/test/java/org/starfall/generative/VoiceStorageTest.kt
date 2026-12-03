package org.starfall.generative

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.database.repositories.VoiceRepository
import org.starfall.generative.database.room.AppDatabase
import org.starfall.generative.features.appdata.logic.buildJsonExport
import org.starfall.generative.features.appdata.logic.parseFullAppDataExport
import org.starfall.generative.shared.model.VoiceService
import org.starfall.generative.shared.model.VoiceSource
import org.starfall.generative.shared.model.preferences.AppPreferences
import org.starfall.generative.shared.model.preferences.normalizeVoiceDelay

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = LibraryTestApplication::class)
class VoiceStorageTest {
    @Test fun version22MigratesAndRetainsTtsWhileVoiceIsIndependent() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "voice-v22-${UUID.randomUUID()}"
        val path = "schemas/${AppDatabase::class.java.name}/22.json"
        val schema = listOf(File(path), File("app/$path")).first { it.isFile }
        val entities = Json.parseToJsonElement(schema.readText()).jsonObject.getValue("database")
            .jsonObject.getValue("entities").jsonArray
        try {
            FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(
                    object : SupportSQLiteOpenHelper.Callback(22) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            entities.forEach { row ->
                                val entity = row.jsonObject
                                val table = entity.getValue("tableName").jsonPrimitive.content
                                fun execute(sql: String) = db.execSQL(sql.replace("\${TABLE_NAME}", table))
                                execute(entity.getValue("createSql").jsonPrimitive.content)
                                entity["indices"]?.jsonArray?.forEach { index ->
                                    execute(index.jsonObject.getValue("createSql").jsonPrimitive.content)
                                }
                            }
                        }
                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                    }
                ).build()
            ).use { helper ->
                helper.writableDatabase.execSQL(
                    "INSERT INTO speech_services (id,name,provider,voice,speed,pitch,sortOrder,instructions,responseFormat,languageCode) " +
                        "VALUES ('tts','Speech','system','Default',1,1,0,'','','')"
                )
            }
            val db = AppDatabase.persistentBuilder(context, name).build()
            try {
                val repo = VoiceRepository(db)
                assertTrue(repo.allServices.first().isEmpty())
                val service = VoiceService("voice", "Recognition", language = "vi")
                repo.save(service)
                assertEquals(listOf(service), VoiceRepository(db).allServices.first())
                repo.delete(service.id)
                assertTrue(VoiceRepository(db).allServices.first().isEmpty())
                assertEquals("tts", db.speechServiceDao().getAllSpeechServices().single().id)
            } finally { db.close() }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun delayDefaultsAndLegacyBackupAreCompatible() {
        val prefs = AppPreferences()
        assertTrue(prefs.voiceModeEnabled)
        assertNull(prefs.selectedVoiceServiceId)
        assertEquals(1.5f, prefs.voiceAutoSendDelaySeconds, 0f)
        assertEquals(1.5f, normalizeVoiceDelay(Float.NaN), 0f)
        assertEquals(0.5f, normalizeVoiceDelay(-1f), 0f)
        assertEquals(10f, normalizeVoiceDelay(100f), 0f)
        assertEquals(2f, normalizeVoiceDelay(1.8f), 0f)
        assertNull(parseFullAppDataExport("""{"speechServices":[]}""").voiceServices)
        val voice = VoiceService("stt", "Transcription", source = VoiceSource.PROVIDER, providerId = "p", modelId = "m")
        val data = buildJsonExport(emptyList(), emptyList(), emptyList(), emptyList(), voiceServices = listOf(voice))
        assertEquals(listOf(voice), parseFullAppDataExport(data).voiceServices)
    }
}
