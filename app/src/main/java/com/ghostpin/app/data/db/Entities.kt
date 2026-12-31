package com.ghostpin.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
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
@Entity(
    tableName = "favorites",
    foreignKeys = [
        ForeignKey(
            entity = FolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["folderId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [Index(value = ["folderId"])]
)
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
@Entity(
    tableName = "history",
    indices = [Index(value = ["timestamp"])]
)
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val lat: Double,
    val lng: Double,
    val type: String = "TELEPORT", // TELEPORT | ROUTE | RANDOM | SHARE | AUTOMATION | SCHEDULE | PATROL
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
@Entity(
    tableName = "schedules",
    foreignKeys = [
        ForeignKey(
            entity = SavedRouteEntity::class,
            parentColumns = ["id"],
            childColumns = ["routeId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["routeId"]),
        Index(value = ["enabled"])
    ]
)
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

@Serializable
@Entity(
    tableName = "profiles",
    indices = [Index(value = ["name"], unique = true)]
)
data class ProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val subtitle: String = "",
    val pollingRateMs: Long = 1000L,
    val jitterEnabled: Boolean = true,
    val jitterMaxMeters: Double = 1.8,
    val accuracyFluctuationEnabled: Boolean = true,
    val accuracyMinMeters: Float = 3.0f,
    val accuracyMaxMeters: Float = 12.0f,
    val autoAltitudeEnabled: Boolean = true,
    val manualAltitudeMeters: Double = 15.0,
    val defaultSpeedKmh: Double = 5.0,
    val turnSlowdownsEnabled: Boolean = true,
    val stopPausesEnabled: Boolean = true,
    val intersectionPauseSeconds: Double = 2.5,
    val cooldownEnabled: Boolean = true,
    val vpnMismatchCheckEnabled: Boolean = true,
    val discreetNotification: Boolean = false,
    val isBuiltIn: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)
