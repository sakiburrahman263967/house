package com.sakib.mymoviehouse.data.local.cache

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [HttpCacheEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class HttpCacheDatabase : RoomDatabase() {

    abstract fun httpCacheDao(): HttpCacheDao

    companion object {
        const val DB_NAME = "mmh_http_cache.db"

        @Volatile
        private var INSTANCE: HttpCacheDatabase? = null

        fun getInstance(context: Context): HttpCacheDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    HttpCacheDatabase::class.java,
                    DB_NAME,
                )
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
