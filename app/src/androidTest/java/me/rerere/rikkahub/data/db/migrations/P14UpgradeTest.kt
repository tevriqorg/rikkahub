package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class P14UpgradeTest {
    @get:Rule val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java,
        emptyList(), FrameworkSQLiteOpenHelperFactory(),
    )

    @Test fun nativeHistorySurvivesUpgrade() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val messages = """[{"role":"assistant","usage":{"promptTokens":7}}]"""
        for (version in 30..32) {
            val name = "p14-synthetic-upgrade-$version"
            helper.createDatabase(name, version).use { db ->
                db.execSQL("INSERT INTO ConversationEntity(id,title,nodes,create_at,update_at) VALUES ('c','history','[]',1,2)")
                db.execSQL("INSERT INTO message_node VALUES ('n','c',0,?,0)", arrayOf(messages))
                db.execSQL("INSERT INTO workspaces(id,name,root,shell_status,created_at,updated_at) VALUES ('w','local','fixture','DISABLED',1,2)")
                if (version >= 31) db.execSQL("INSERT INTO usage_record(created_at,source,prompt_tokens,completion_tokens,cached_tokens) VALUES (1,'CHAT',9,0,0)")
                if (version == 32) db.execSQL("UPDATE workspaces SET type='SSH', ssh_config='synthetic'")
            }
            // Use the shipping path, including SQLite extensions and the onOpen callback.
            val room = AppDatabaseFactory.create(context, name)
            try {
                val db = room.openHelper.writableDatabase
                assertEquals(32, db.version)
                db.query("SELECT c.title,m.messages FROM ConversationEntity c JOIN message_node m ON c.id=m.conversation_id").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("history", it.getString(0))
                    assertEquals(messages, it.getString(1))
                }
                db.query("SELECT type,ssh_config FROM workspaces WHERE id='w'").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(if (version == 32) "SSH" else "LOCAL", it.getString(0))
                    assertEquals(if (version == 32) "synthetic" else null, it.getString(1))
                }
                db.query("SELECT SUM(prompt_tokens) FROM usage_record").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(if (version == 30) 7 else 9, it.getInt(0))
                }
            } finally {
                room.close()
                context.deleteDatabase(name)
            }
        }
    }
}
