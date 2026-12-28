package com.faznet.tv.data.db

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Every database an older version may have left on a device opens with this one, and keeps what is in it. Fails when the
 * database gets a new version without a migration, or changes without a new version.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SchemaTest {
    private val c: Context = ApplicationProvider.getApplicationContext()
    private val schemas = File("schemas/com.faznet.tv.data.db.FaznetDatabase").listFiles { f -> f.extension == "json" }!!

    @Test fun olderDatabasesOpenAndKeepTheirRows() {
        assertTrue(schemas.isNotEmpty())
        for (file in schemas) {
            c.deleteDatabase("faznet.db")
            val schema = JSONObject(file.readText()).getJSONObject("database")
            create(schema)
            val db = FaznetDatabase.create(c)
            // The first use opens it: Room migrates and compares every table.
            db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM playlist_state").use { r ->
                r.moveToFirst()
                assertEquals("rows after opening ${file.name}", 1, r.getInt(0))
            }
            db.close()
        }
    }

    private fun create(schema: JSONObject) {
        val path = c.getDatabasePath("faznet.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i)
                val table = e.getString("tableName")
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = e.optJSONArray("indices")
                if (indices != null) for (k in 0 until indices.length()) {
                    db.execSQL(indices.getJSONObject(k).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL("INSERT INTO playlist_state (playlistId, channelCount, checkedAt) VALUES ('p', 0, 0)")
            db.version = schema.getInt("version")
        }
    }
}
