package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class FamilyAccount(
  @DocumentId val id: String = "",
  val userId: String = "",
  val displayName: String = "",
  val email: String = "",
  val parentPinHash: String? = null,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ChildDevice(
  @DocumentId val id: String = "",
  val userId: String = "",
  val name: String = "",
  val deviceModel: String = "",
  val pairingCode: String = "",
  @get:PropertyName("isOnline") @PropertyName("isOnline") val isOnline: Boolean = true,
  val batteryLevel: Int = 100,
  val monitoringActive: Boolean = true,
  val lastLatitude: Double? = null,
  val lastLongitude: Double? = null,
  val lastAddress: String? = null,
  val lastLocationAt: Timestamp? = null,
  val safeZoneRadiusMeters: Int = 500,
  val safeZoneLat: Double? = null,
  val safeZoneLng: Double? = null,
  val contentFilterEnabled: Boolean = true,
  val blockAdult: Boolean = true,
  val blockGambling: Boolean = true,
  val blockViolence: Boolean = true,
  val blockSocial: Boolean = false,
  val dailyScreenLimitMinutes: Int = 120,
  val activeCheckInRequest: String = "none",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class LocationPoint(
  @DocumentId val id: String = "",
  val userId: String = "",
  val latitude: Double = 0.0,
  val longitude: Double = 0.0,
  val accuracyMeters: Double = 0.0,
  val address: String = "",
  val capturedAtMillis: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class AppRestrictionRule(
  @DocumentId val id: String = "",
  val userId: String = "",
  val packageName: String = "",
  val appName: String = "",
  @get:PropertyName("isBlocked") @PropertyName("isBlocked") val isBlocked: Boolean = false,
  val dailyLimitMinutes: Int = 60,
  val usedMinutesToday: Int = 0,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ChildNotificationLog(
  @DocumentId val id: String = "",
  val userId: String = "",
  val packageName: String = "",
  val appName: String = "",
  val title: String = "",
  val content: String = "",
  val flaggedContent: Boolean = false,
  val capturedAtMillis: Long = 0L,
  val syncedFromOffline: Boolean = false,
  @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ChildCallLog(
  @DocumentId val id: String = "",
  val userId: String = "",
  val phoneNumber: String = "",
  val contactName: String = "",
  val callType: String = "INCOMING",
  val durationSeconds: Int = 0,
  val capturedAtMillis: Long = 0L,
  val syncedFromOffline: Boolean = false,
  @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class BlockedContentEvent(
  @DocumentId val id: String = "",
  val userId: String = "",
  val eventType: String = "WEBSITE",
  val target: String = "",
  val reason: String = "",
  val capturedAtMillis: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class DeviceCheckIn(
  @DocumentId val id: String = "",
  val userId: String = "",
  val channel: String = "CAMERA",
  val status: String = "CAPTURED",
  val summary: String = "",
  val audioLevelDb: Double? = null,
  val previewBase64: String? = null,
  val foregroundApp: String? = null,
  val capturedAtMillis: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class BlockedDomainRule(
  @DocumentId val id: String = "",
  val userId: String = "",
  val domain: String = "",
  val category: String = "CUSTOM",
  @get:PropertyName("isEnabled") @PropertyName("isEnabled") val isEnabled: Boolean = true,
  @ServerTimestamp val createdAt: Timestamp? = null,
)
