package com.ghostpin.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        FolderEntity::class,
        FavoriteEntity::class,
        HistoryEntity::class,
        SavedRouteEntity::class,
        ScheduleEntity::class,
        ProfileEntity::class,
        PlaylistEntity::class,
        PlaylistStepEntity::class
    ],
    version = 3,
    exportSchema = true
)
abstract class GhostPinDatabase : RoomDatabase() {
    abstract fun folderDao(): FolderDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun historyDao(): HistoryDao
    abstract fun savedRouteDao(): SavedRouteDao
    abstract fun scheduleDao(): ScheduleDao
    abstract fun profileDao(): ProfileDao
    abstract fun playlistDao(): PlaylistDao

    companion object {
        @Volatile
        private var INSTANCE: GhostPinDatabase? = null

        fun getInstance(context: Context): GhostPinDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    GhostPinDatabase::class.java,
                    "ghostpin.db"
                )
                    .addMigrations(DatabaseMigrations.MIGRATION_1_2, DatabaseMigrations.MIGRATION_2_3)
                    .addCallback(object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            super.onCreate(db)
                            DatabaseMigrations.seedDefaultProfiles(db)
                        }
                    })
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
