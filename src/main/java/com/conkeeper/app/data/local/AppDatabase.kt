package com.conkeeper.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [GiftIcon::class, ProcessedItem::class, SyncCheckpoint::class, WatchFolder::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun giftIconDao(): GiftIconDao
    abstract fun processedItemDao(): ProcessedItemDao
    abstract fun syncCheckpointDao(): SyncCheckpointDao
    abstract fun watchFolderDao(): WatchFolderDao

    companion object {
        const val NAME = "conkeeper.db"

        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    NAME,
                ).build().also { instance = it }
            }
    }
}