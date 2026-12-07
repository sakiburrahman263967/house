package com.sakib.mymoviehouse.download.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        DownloadItemEntity::class,
        DownloadSegmentEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class DownloadDatabase : RoomDatabase() {

    abstract fun downloadDao(): DownloadDao

    companion object {
        @Volatile
        private var INSTANCE: DownloadDatabase? = null

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_items ADD COLUMN saveLocationType TEXT NOT NULL DEFAULT 'APP_PRIMARY'")
                db.execSQL("ALTER TABLE download_items ADD COLUMN saveTreeUri TEXT")
                db.execSQL("ALTER TABLE download_items ADD COLUMN finalUri TEXT")
                db.execSQL("ALTER TABLE download_items ADD COLUMN finalPath TEXT")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE download_items ADD COLUMN containerFormat TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE download_items ADD COLUMN videoCodec TEXT")
                db.execSQL("ALTER TABLE download_items ADD COLUMN audioCodec TEXT")
                db.execSQL("ALTER TABLE download_items ADD COLUMN resolutionLabel TEXT")
                db.execSQL("ALTER TABLE download_items ADD COLUMN mediaDurationMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE download_items ADD COLUMN mediaValidated INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): DownloadDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    DownloadDatabase::class.java,
                    "mmh_downloads.db",
                )
                    .addMigrations(MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
