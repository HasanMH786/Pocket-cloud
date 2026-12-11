package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        MovieEntity::class,
        TrackEntity::class,
        SharedFolderEntity::class,
        LockedEntryEntity::class,
        SavedPeerEntity::class,
        ServerLogEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class PocketCloudDatabase : RoomDatabase() {
    abstract fun dao(): PocketCloudDao

    companion object {
        @Volatile
        private var INSTANCE: PocketCloudDatabase? = null

        fun getInstance(context: Context): PocketCloudDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    PocketCloudDatabase::class.java,
                    "pocketcloud_local.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
