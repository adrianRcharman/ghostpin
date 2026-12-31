package com.ghostpin.app.data.backup

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Version-dispatching backup schema migrator (v1 -> v2 -> ...).
 * Strips transient runtime flags during migration so restores never start
 * unexpected background servers or fake active state.
 */
object BackupMigrator {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun peekVersion(rawJson: String): Int {
        val elem = json.parseToJsonElement(rawJson).jsonObject
        return elem["version"]?.jsonPrimitive?.intOrNull ?: 1
    }

    fun migrateToLatest(rawJson: String): GhostPinBackupV2 {
        val version = peekVersion(rawJson)
        val latest = when (version) {
            1 -> migrateV1ToV2(json.decodeFromString(GhostPinBackupV1.serializer(), rawJson))
            2 -> json.decodeFromString(GhostPinBackupV2.serializer(), rawJson)
            else -> if (version > GhostPinBackupV2.CURRENT_SCHEMA_VERSION) {
                throw IllegalArgumentException(
                    "Backup version $version is newer than supported schema (${GhostPinBackupV2.CURRENT_SCHEMA_VERSION})"
                )
            } else {
                migrateV1ToV2(json.decodeFromString(GhostPinBackupV1.serializer(), rawJson))
            }
        }
        return latest.copy(
            settings = latest.settings?.copy(
                wasActiveBeforeShutdown = false,
                localApiEnabled = false
            )
        )
    }

    private fun migrateV1ToV2(v1: GhostPinBackupV1): GhostPinBackupV2 = GhostPinBackupV2(
        version = GhostPinBackupV2.CURRENT_SCHEMA_VERSION,
        exportedAtEpochMs = v1.exportedAtEpochMs,
        folders = v1.folders,
        favorites = v1.favorites,
        routes = v1.routes,
        schedules = v1.schedules,
        profiles = emptyList(),
        history = v1.history,
        settings = v1.settings.copy(
            wasActiveBeforeShutdown = false,
            localApiEnabled = false
        )
    )
}
