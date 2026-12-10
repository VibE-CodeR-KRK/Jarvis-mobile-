package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        MessageFtsEntity::class,
        MemoryFactEntity::class,
        MemoryFactFtsEntity::class,
        PreferenceEntity::class,
        InstalledModelEntity::class,
        AgentAuditEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class JarvisDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun memoryFactDao(): MemoryFactDao
    abstract fun preferenceDao(): PreferenceDao
    abstract fun installedModelDao(): InstalledModelDao
    abstract fun agentAuditDao(): AgentAuditDao

    companion object {
        @Volatile
        private var INSTANCE: JarvisDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `installed_models` (
                        `id` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `family` TEXT NOT NULL,
                        `parameterCount` TEXT NOT NULL,
                        `quantization` TEXT NOT NULL,
                        `format` TEXT NOT NULL,
                        `compatibleBackend` TEXT NOT NULL,
                        `fileSizeGb` REAL NOT NULL,
                        `estimatedRamGb` REAL NOT NULL,
                        `contextWindow` INTEGER NOT NULL,
                        `downloadUrl` TEXT NOT NULL,
                        `localFilePath` TEXT,
                        `partialFilePath` TEXT,
                        `expectedSha256` TEXT NOT NULL,
                        `verifiedSha256` TEXT,
                        `expectedBytes` INTEGER NOT NULL,
                        `downloadedBytes` INTEGER NOT NULL,
                        `downloadState` TEXT NOT NULL,
                        `errorMessage` TEXT,
                        `notes` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `agent_audits` (
                        `id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `targetApp` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `stepsSummary` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `sensitivity` TEXT NOT NULL,
                        `confirmationPrompt` TEXT,
                        `durationMs` INTEGER,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `messages_fts` USING FTS4(`content` TEXT NOT NULL, content=`messages`)"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_messages_fts_BEFORE_UPDATE BEFORE UPDATE ON `messages` BEGIN DELETE FROM `messages_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_messages_fts_BEFORE_DELETE BEFORE DELETE ON `messages` BEGIN DELETE FROM `messages_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_messages_fts_AFTER_UPDATE AFTER UPDATE ON `messages` BEGIN INSERT INTO `messages_fts`(`docid`, `content`) VALUES (NEW.`rowid`, NEW.`content`); END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_messages_fts_AFTER_INSERT AFTER INSERT ON `messages` BEGIN INSERT INTO `messages_fts`(`docid`, `content`) VALUES (NEW.`rowid`, NEW.`content`); END"
                )
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `memory_facts_fts` USING FTS4(`keyLabel` TEXT NOT NULL, `content` TEXT NOT NULL, content=`memory_facts`)"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memory_facts_fts_BEFORE_UPDATE BEFORE UPDATE ON `memory_facts` BEGIN DELETE FROM `memory_facts_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memory_facts_fts_BEFORE_DELETE BEFORE DELETE ON `memory_facts` BEGIN DELETE FROM `memory_facts_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memory_facts_fts_AFTER_UPDATE AFTER UPDATE ON `memory_facts` BEGIN INSERT INTO `memory_facts_fts`(`docid`, `keyLabel`, `content`) VALUES (NEW.`rowid`, NEW.`keyLabel`, NEW.`content`); END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memory_facts_fts_AFTER_INSERT AFTER INSERT ON `memory_facts` BEGIN INSERT INTO `memory_facts_fts`(`docid`, `keyLabel`, `content`) VALUES (NEW.`rowid`, NEW.`keyLabel`, NEW.`content`); END"
                )
                db.execSQL("INSERT INTO `messages_fts`(`messages_fts`) VALUES('rebuild')")
                db.execSQL("INSERT INTO `memory_facts_fts`(`memory_facts_fts`) VALUES('rebuild')")
            }
        }

        fun getInstance(context: Context): JarvisDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    JarvisDatabase::class.java,
                    "jarvis_local.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
