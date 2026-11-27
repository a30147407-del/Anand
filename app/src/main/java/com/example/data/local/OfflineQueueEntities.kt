package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "offline_notifications")
data class OfflineNotificationEntity(
  @PrimaryKey val id: String,
  val childId: String,
  val packageName: String,
  val appName: String,
  val title: String,
  val content: String,
  val flaggedContent: Boolean,
  val capturedAtMillis: Long,
  val synced: Boolean = false,
)

@Entity(tableName = "offline_call_logs")
data class OfflineCallLogEntity(
  @PrimaryKey val id: String,
  val childId: String,
  val phoneNumber: String,
  val contactName: String,
  val callType: String,
  val durationSeconds: Int,
  val capturedAtMillis: Long,
  val synced: Boolean = false,
)

@Entity(tableName = "offline_locations")
data class OfflineLocationEntity(
  @PrimaryKey val id: String,
  val childId: String,
  val latitude: Double,
  val longitude: Double,
  val accuracyMeters: Double,
  val address: String,
  val capturedAtMillis: Long,
  val synced: Boolean = false,
)

@Entity(tableName = "offline_blocked_events")
data class OfflineBlockedEventEntity(
  @PrimaryKey val id: String,
  val childId: String,
  val eventType: String,
  val target: String,
  val reason: String,
  val capturedAtMillis: Long,
  val synced: Boolean = false,
)

@Entity(tableName = "offline_checkins")
data class OfflineCheckInEntity(
  @PrimaryKey val id: String,
  val childId: String,
  val channel: String,
  val status: String,
  val summary: String,
  val audioLevelDb: Double?,
  val previewBase64: String?,
  val foregroundApp: String?,
  val capturedAtMillis: Long,
  val synced: Boolean = false,
)
