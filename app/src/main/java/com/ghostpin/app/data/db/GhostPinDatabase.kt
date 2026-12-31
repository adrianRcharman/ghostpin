package com.ghostpin.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        FolderEntity::class,
        FavoriteEntity::class,
        HistoryEntity::class,
        SavedRouteEntity::class,
        ScheduleEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class GhostPinDatabase : RoomDatabase() {
    abstract fun folderDao(): FolderDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun historyDao(): HistoryDao
    abstract fun savedRouteDao(): SavedRouteDao
    abstract fun scheduleDao(): ScheduleDao

    companion object {
        @Volatile
        private var INSTANCE: GhostPinDatabase? = null

        fun getInstance(context: Context): GhostPinDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    GhostPinDatabase::class.java,
                    "ghostpin.db"
                ).fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
