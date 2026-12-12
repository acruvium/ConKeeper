package com.conkeeper.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [GiftIcon::class, ProcessedItem::class, SyncCheckpoint::class, WatchFolder::class, SendRecord::class],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun giftIconDao(): GiftIconDao
    abstract fun processedItemDao(): ProcessedItemDao
    abstract fun syncCheckpointDao(): SyncCheckpointDao
    abstract fun watchFolderDao(): WatchFolderDao
    abstract fun sendRecordDao(): SendRecordDao

    companion object {
        const val NAME = "conkeeper.db"

        /** v1.2.0: 보낸 기록 테이블 추가. 기존 데이터는 그대로 둔다. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `send_record` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`giftIconId` INTEGER NOT NULL, `channel` TEXT NOT NULL, " +
                        "`recipient` TEXT NOT NULL, `sentAt` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_send_record_giftIconId` ON `send_record` (`giftIconId`)")
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    NAME,
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
    }
}