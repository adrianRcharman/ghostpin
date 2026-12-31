package com.ghostpin.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val colorHex: String = "#00D4AA",
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val lat: Double,
    val lng: Double,
    val alt: Double = 0.0,
    val folderId: Long? = null,
    val colorHex: String = "#00D4AA",
    val tagsCsv: String = "",
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val lat: Double,
    val lng: Double,
    val type: String = "TELEPORT", // TELEPORT | ROUTE | RANDOM | SHARE | AUTOMATION | SCHEDULE
    val distanceJumpedMeters: Double = 0.0,
    val timestamp: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "saved_routes")
data class SavedRouteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val waypointsJson: String,
    val snappedPointsJson: String,
    val totalDistanceMeters: Double,
    val defaultSpeedKmh: Double = 5.0,
    val loopMode: String = "STOP",
    val routingProfile: String = "FOOT",
    val snapToRoads: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "schedules")
data class ScheduleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val hour: Int,
    val minute: Int,
    val daysMask: Int = 0b1111111, // bit 0 = Mon .. bit 6 = Sun
    val actionType: String = "START_PIN", // START_PIN | START_ROUTE | STOP
    val targetLat: Double = 0.0,
    val targetLng: Double = 0.0,
    val targetName: String = "",
    val routeId: Long? = null,
    val enabled: Boolean = true
)
