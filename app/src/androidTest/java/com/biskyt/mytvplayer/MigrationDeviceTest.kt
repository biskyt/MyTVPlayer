package com.biskyt.mytvplayer

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.biskyt.mytvplayer.data.db.AppDatabase
import com.biskyt.mytvplayer.data.db.CAT_LIVE
import com.biskyt.mytvplayer.data.db.PlaylistEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The newest database upgrades and their SQL on Android's own SQLite. Android 7.1 has SQLite 3.9.2, which does not
 * know some SQL that the JVM tests' newer SQLite accepts (for example DROP COLUMN, RENAME COLUMN and UPSERT).
 */
@RunWith(AndroidJUnit4::class)
class MigrationDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, AppDatabase::class.java)

    @Test
    fun the_upgrade_to_version_16_adds_the_list_keys() {
        helper.createDatabase(NAME, 15).close()
        helper.runMigrationsAndValidate(NAME, 16, true).use { db ->
            db.query("SELECT COUNT(*) FROM list_sum").use {
                it.moveToFirst()
                assertEquals(0, it.getInt(0))
            }
        }
    }

    @Test
    fun a_list_key_is_saved_and_deleted_with_its_playlist() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, AppDatabase::class.java).build()
        try {
            val id = db.playlists().insert(PlaylistEntity(name = "P", server = "http://x", username = "u", password = "p"))
            db.listSums().save(id, CAT_LIVE, 7)
            db.listSums().save(id, CAT_LIVE, 8)
            assertEquals(8L, db.listSums().key(id, CAT_LIVE))
            db.playlists().delete(id)
            assertEquals(null, db.listSums().key(id, CAT_LIVE))
        } finally {
            db.close()
        }
    }

    private companion object {
        const val NAME = "migration-device-test"
    }
}
