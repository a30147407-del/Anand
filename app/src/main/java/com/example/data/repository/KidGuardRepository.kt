package com.example.data.repository

import android.content.Context
import android.os.Build
import com.example.R
import com.example.data.local.OfflineBlockedEventEntity
import com.example.data.local.OfflineCallLogEntity
import com.example.data.local.OfflineCheckInEntity
import com.example.data.local.OfflineLocationEntity
import com.example.data.local.OfflineNotificationEntity
import com.example.data.local.OfflineQueueDao
import com.example.data.model.AppRestrictionRule
import com.example.data.model.BlockedContentEvent
import com.example.data.model.BlockedDomainRule
import com.example.data.model.ChildCallLog
import com.example.data.model.ChildDevice
import com.example.data.model.ChildNotificationLog
import com.example.data.model.DeviceCheckIn
import com.example.data.model.FamilyAccount
import com.example.data.model.LocationPoint
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class KidGuardRepository(
  private val db: FirebaseFirestore,
  private val auth: FirebaseAuth = Firebase.auth,
  private val offlineDao: OfflineQueueDao? = null,
) {
  constructor(
    context: Context,
    offlineDao: OfflineQueueDao? = null,
  ) : this(
    db =
      FirebaseFirestore.getInstance(
        context.applicationContext.getString(R.string.firestore_database_id)
      ),
    auth = Firebase.auth,
    offlineDao = offlineDao,
  )

  private fun requireUserId(): String {
    return auth.currentUser?.uid
      ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
  }

  private fun childRef(uid: String, childId: String) =
    db.collection("users").document(uid).collection("children").document(childId)

  suspend fun ensureFamilyAccount(
    displayName: String,
    email: String,
  ): Result<Unit> {
    val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Not signed in"))
    val docRef = db.collection("users").document(uid)
    return try {
      val existing = docRef.get().await()
      if (!existing.exists()) {
        val payload =
          mapOf(
            "userId" to uid,
            "displayName" to displayName.ifBlank { "Parent Guardian" }.take(100),
            "email" to email.take(150),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
          )
        docRef.set(payload).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, docRef.path, auth)
      Result.failure(e)
    }
  }

  fun observeChildren(userId: String): Flow<List<ChildDevice>> = flow {
    val path = "users/$userId/children"
    db.collection("users")
      .document(userId)
      .collection("children")
      .snapshots()
      .map { snapshot ->
        snapshot
          .toObjects(ChildDevice::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .sortedBy { it.name.lowercase() }
      }
      .catch { error ->
        if (auth.currentUser?.uid == userId) {
          handleFirestoreError(error, OperationType.LIST, path, auth)
        }
        throw error
      }
      .collect { emit(it) }
  }

  suspend fun createChildProfile(
    childId: String = "child_${UUID.randomUUID().toString().take(8)}",
    name: String,
    deviceModel: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android Device" },
    dailyScreenLimitMinutes: Int = 120,
  ): Result<String> {
    val uid = requireUserId()
    val docRef = childRef(uid, childId)
    val pairingCode = "KG${(1000..9999).random()}"
    val payload =
      mapOf(
        "userId" to uid,
        "name" to name.trim().ifBlank { "Child Device" }.take(60),
        "deviceModel" to deviceModel.take(100),
        "pairingCode" to pairingCode,
        "isOnline" to true,
        "batteryLevel" to 100,
        "monitoringActive" to true,
        "safeZoneRadiusMeters" to 500,
        "contentFilterEnabled" to true,
        "blockAdult" to true,
        "blockGambling" to true,
        "blockViolence" to true,
        "blockSocial" to false,
        "dailyScreenLimitMinutes" to dailyScreenLimitMinutes.coerceIn(0, 1440),
        "activeCheckInRequest" to "none",
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp(),
      )
    return try {
      docRef.set(payload).await()
      Result.success(childId)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, docRef.path, auth)
      Result.failure(e)
    }
  }

  suspend fun updateChildPolicy(
    childId: String,
    contentFilterEnabled: Boolean? = null,
    blockAdult: Boolean? = null,
    blockGambling: Boolean? = null,
    blockViolence: Boolean? = null,
    blockSocial: Boolean? = null,
    dailyScreenLimitMinutes: Int? = null,
    safeZoneRadiusMeters: Int? = null,
    safeZoneLat: Double? = null,
    safeZoneLng: Double? = null,
    activeCheckInRequest: String? = null,
  ): Result<Unit> {
    val uid = requireUserId()
    val docRef = childRef(uid, childId)
    val updates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
    contentFilterEnabled?.let { updates["contentFilterEnabled"] = it }
    blockAdult?.let { updates["blockAdult"] = it }
    blockGambling?.let { updates["blockGambling"] = it }
    blockViolence?.let { updates["blockViolence"] = it }
    blockSocial?.let { updates["blockSocial"] = it }
    dailyScreenLimitMinutes?.let { updates["dailyScreenLimitMinutes"] = it.coerceIn(0, 1440) }
    safeZoneRadiusMeters?.let { updates["safeZoneRadiusMeters"] = it.coerceIn(50, 50000) }
    safeZoneLat?.let { updates["safeZoneLat"] = it }
    safeZoneLng?.let { updates["safeZoneLng"] = it }
    activeCheckInRequest?.let { updates["activeCheckInRequest"] = it }

    return try {
      docRef.update(updates).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, docRef.path, auth)
      Result.failure(e)
    }
  }

  suspend fun updateChildTelemetry(
    childId: String,
    isOnline: Boolean,
    batteryLevel: Int,
    monitoringActive: Boolean,
    latitude: Double? = null,
    longitude: Double? = null,
    address: String? = null,
  ): Result<Unit> {
    val uid = requireUserId()
    val docRef = childRef(uid, childId)
    val updates =
      mutableMapOf<String, Any>(
        "isOnline" to isOnline,
        "batteryLevel" to batteryLevel.coerceIn(0, 100),
        "monitoringActive" to monitoringActive,
        "updatedAt" to FieldValue.serverTimestamp(),
      )
    if (latitude != null && longitude != null) {
      updates["lastLatitude"] = latitude
      updates["lastLongitude"] = longitude
      updates["lastAddress"] = (address ?: "%.5f, %.5f".format(latitude, longitude)).take(200)
      updates["lastLocationAt"] = FieldValue.serverTimestamp()
    }
    return try {
      docRef.update(updates).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, docRef.path, auth)
      Result.failure(e)
    }
  }

  fun observeLocations(userId: String, childId: String): Flow<List<LocationPoint>> =
    childRef(userId, childId)
      .collection("locations")
      .orderBy("capturedAtMillis", Query.Direction.DESCENDING)
      .limit(40)
      .snapshots()
      .map { it.toObjects(LocationPoint::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
      .catch { error ->
        if (auth.currentUser?.uid == userId) {
          handleFirestoreError(error, OperationType.LIST, "users/$userId/children/$childId/locations", auth)
        }
        throw error
      }

  suspend fun recordLocationOfflineFirst(
    childId: String,
    latitude: Double,
    longitude: Double,
    accuracyMeters: Double,
    address: String,
    isNetworkAvailable: Boolean,
    capturedAtMillis: Long = System.currentTimeMillis(),
    batteryLevel: Int = 100,
  ): Result<String> {
    val id = "loc_${capturedAtMillis}_${UUID.randomUUID().toString().take(6)}"
    offlineDao?.insertLocation(
      OfflineLocationEntity(
        id = id,
        childId = childId,
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = accuracyMeters,
        address = address.take(200),
        capturedAtMillis = capturedAtMillis,
        synced = false,
      )
    )
    if (!isNetworkAvailable || auth.currentUser == null) {
      return Result.success(id)
    }
    return pushLocationToFirestore(
        id = id,
        childId = childId,
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = accuracyMeters,
        address = address,
        capturedAtMillis = capturedAtMillis,
        batteryLevel = batteryLevel,
      )
      .onSuccess { offlineDao?.markLocationSynced(id) }
      .map { id }
  }

  private suspend fun pushLocationToFirestore(
    id: String,
    childId: String,
    latitude: Double,
    longitude: Double,
    accuracyMeters: Double,
    address: String,
    capturedAtMillis: Long,
    batteryLevel: Int = 100,
  ): Result<Unit> {
    val uid = requireUserId()
    val docRef = childRef(uid, childId).collection("locations").document(id)
    val payload =
      mapOf(
        "userId" to uid,
        "latitude" to latitude,
        "longitude" to longitude,
        "accuracyMeters" to accuracyMeters.coerceIn(0.0, 100000.0),
        "address" to address.take(200),
        "capturedAtMillis" to capturedAtMillis,
        "createdAt" to FieldValue.serverTimestamp(),
      )
    return try {
      docRef.set(payload).await()
      updateChildTelemetry(
        childId = childId,
        isOnline = true,
        batteryLevel = batteryLevel.coerceIn(0, 100),
        monitoringActive = true,
        latitude = latitude,
        longitude = longitude,
        address = address,
      )
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, docRef.path, auth)
      Result.failure(e)
    }
  }

  fun observeAppRules(userId: String, childId: String): Flow<List<AppRestrictionRule>> =
    childRef(userId, childId)
      .collection("app_rules")
      .snapshots()
      .map { snapshot ->
        snapshot
          .toObjects(AppRestrictionRule::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .sortedBy { it.appName.lowercase() }
      }
      .catch { error ->
        if (auth.currentUser?.uid == userId) {
          handleFirestoreError(error, OperationType.LIST, "users/$userId/children/$childId/app_rules", auth)
        }
        throw error
      }

  suspend fun upsertAppRule(
    childId: String,
    packageName: String,
    appName: String,
    isBlocked: Boolean,
    dailyLimitMinutes: Int,
    usedMinutesToday: Int,
  ): Result<Unit> {
    val uid = requireUserId()
    val safeId = packageName.replace(Regex("[^a-zA-Z0-9_\\-.]"), "_").take(120)
    val docRef = childRef(uid, childId).collection("app_rules").document(safeId)
    return try {
      val existing = docRef.get().await()
      if (!existing.exists()) {
        val payload =
          mapOf(
            "userId" to uid,
            "packageName" to packageName.take(150),
            "appName" to appName.take(100),
            "isBlocked" to isBlocked,
            "dailyLimitMinutes" to dailyLimitMinutes.coerceIn(0, 1440),
            "usedMinutesToday" to usedMinutesToday.coerceIn(0, 1440),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
          )
        docRef.set(payload).await()
      } else {
        docRef
          .update(
            mapOf(
              "appName" to appName.take(100),
              "isBlocked" to isBlocked,
              "dailyLimitMinutes" to dailyLimitMinutes.coerceIn(0, 1440),
              "usedMinutesToday" to usedMinutesToday.coerceIn(0, 1440),
              "updatedAt" to FieldValue.serverTimestamp(),
            )
          )
          .await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, docRef.path, auth)
      Result.failure(e)
    }
  }

  fun observeNotifications(userId: String, childId: String): Flow<List<ChildNotificationLog>> =
    childRef(userId, childId)
      .collection("notifications")
      .orderBy("capturedAtMillis", Query.Direction.DESCENDING)
      .limit(100)
      .snapshots()
      .map { it.toObjects(ChildNotificationLog::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
      .catch { error ->
        if (auth.currentUser?.uid == userId) {
          handleFirestoreError(error, OperationType.LIST, "users/$userId/children/$childId/notifications", auth)
        }
        throw error
      }

  suspend fun saveNotificationOfflineFirst(
    childId: String,
    packageName: String,
    appName: String,
    title: String,
    content: String,
    flaggedContent: Boolean,
    isNetworkAvailable: Boolean,
    capturedAtMillis: Long = System.currentTimeMillis(),
  ): Result<String> {
    val id = "ntf_${capturedAtMillis}_${UUID.randomUUID().toString().take(6)}"
    offlineDao?.insertNotification(
      OfflineNotificationEntity(
        id = id,
        childId = childId,
        packageName = packageName.take(150),
        appName = appName.ifBlank { packageName }.take(100),
        title = title.take(200),
        content = content.take(1000),
        flaggedContent = flaggedContent,
        capturedAtMillis = capturedAtMillis,
        synced = false,
      )
    )
    if (!isNetworkAvailable || auth.currentUser == null) {
      return Result.success(id)
    }
    return pushNotificationToFirestore(
        id = id,
        childId = childId,
        packageName = packageName,
        appName = appName,
        title = title,
        content = content,
        flaggedContent = flaggedContent,
        capturedAtMillis = capturedAtMillis,
        syncedFromOffline = false,
      )
      .onSuccess { offlineDao?.markNotificationSynced(id) }
      .map { id }
  }

  private suspend fun pushNotificationToFirestore(
    id: String,
    childId: String,
    packageName: String,
    appName: String,
    title: String,
    content: String,
    flaggedContent: Boolean,
    capturedAtMillis: Long,
    syncedFromOffline: Boolean,
  ): Result<Unit> {
    val uid = requireUserId()
    val docRef = childRef(uid, childId).collection("notifications").document(id)
    val payload =
      mapOf(
        "userId" to uid,
        "packageName" to packageName.ifBlank { "unknown.app" }.take(150),
        "appName" to appName.ifBlank { "App" }.take(100),
        "title" to title.take(200),
        "content" to content.take(1000),
        "flaggedContent" to flaggedContent,
        "capturedAtMillis" to capturedAtMillis,
        "syncedFromOffline" to syncedFromOffline,
        "createdAt" to FieldValue.serverTimestamp(),
      )
    return try {
      docRef.set(payload).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, docRef.path, auth)
      Result.failure(e)
    }
  }

  fun observeCallLogs(userId: String, childId: String): Flow<List<ChildCallLog>> =
    childRef(userId, childId)
      .collection("call_logs")
      .orderBy("capturedAtMillis", Query.Direction.DESCENDING)
      .limit(100)
      .snapshots()
      .map { it.toObjects(ChildCallLog::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
      .catch { error ->
        if (auth.currentUser?.uid == userId) {
          handleFirestoreError(error, OperationType.LIST, "users/$userId/children/$childId/call_logs", auth)
        }
        throw error
      }

  suspend fun saveCallLogOfflineFirst(
    childId: String,
    phoneNumber: String,
    contactName: String,
    callType: String,
    durationSeconds: Int,
    isNetworkAvailable: Boolean,
    capturedAtMillis: Long = System.currentTimeMillis(),
    customId: String? = null,
  ): Result<String> {
    val id = customId ?: "call_${capturedAtMillis}_${UUID.randomUUID().toString().take(6)}"
    val normalizedType =
      if (callType in setOf("INCOMING", "OUTGOING", "MISSED", "REJECTED")) callType else "INCOMING"
    offlineDao?.insertCallLog(
      OfflineCallLogEntity(
        id = id,
        childId = childId,
        phoneNumber = phoneNumber.ifBlank { "Unknown" }.take(60),
        contactName = contactName.take(100),
        callType = normalizedType,
        durationSeconds = durationSeconds.coerceIn(0, 86400),
        capturedAtMillis = capturedAtMillis,
        synced = false,
      )
    )
    if (!isNetworkAvailable || auth.currentUser == null) {
      return Result.success(id)
    }
    return pushCallLogToFirestore(
        id = id,
        childId = childId,
        phoneNumber = phoneNumber,
        contactName = contactName,
        callType = normalizedType,
        durationSeconds = durationSeconds,
        capturedAtMillis = capturedAtMillis,
        syncedFromOffline = false,
      )
      .onSuccess { offlineDao?.markCallLogSynced(id) }
      .map { id }
  }

  private suspend fun pushCallLogToFirestore(
    id: String,
    childId: String,
    phoneNumber: String,
    contactName: String,
    callType: String,
    durationSeconds: Int,
    capturedAtMillis: Long,
    syncedFromOffline: Boolean,
  ): Result<Unit> {
    val uid = requireUserId()
    val docRef = childRef(uid, childId).collection("call_logs").document(id)
    val payload =
      mapOf(
        "userId" to uid,
        "phoneNumber" to phoneNumber.ifBlank { "Unknown" }.take(60),
        "contactName" to contactName.take(100),
        "callType" to callType,
        "durationSeconds" to durationSeconds.coerceIn(0, 86400),
        "capturedAtMillis" to capturedAtMillis,
        "syncedFromOffline" to syncedFromOffline,
        "createdAt" to FieldValue.serverTimestamp(),
      )
    return try {
      docRef.set(payload).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, docRef.path, auth)
      Result.failure(e)
    }
  }

  fun observeBlockedEvents(userId: String, childId: String): Flow<List<BlockedContentEvent>> =
    childRef(userId, childId)
      .collection("blocked_events")
      .orderBy("capturedAtMillis", Query.Direction.DESCENDING)
      .limit(80)
      .snapshots()
      .map { it.toObjects(BlockedContentEvent::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
      .catch { error ->
        if (auth.currentUser?.uid == userId) {
          handleFirestoreError(error, OperationType.LIST, "users/$userId/children/$childId/blocked_events", auth)
        }
        throw error
      }

  suspend fun saveBlockedEventOfflineFirst(
    childId: String,
    eventType: String,
    target: String,
    reason: String,
    isNetworkAvailable: Boolean,
    capturedAtMillis: Long = System.currentTimeMillis(),
  ): Result<String> {
    val id = "blk_${capturedAtMillis}_${UUID.randomUUID().toString().take(6)}"
    val validType = if (eventType in setOf("WEBSITE", "APP_LIMIT", "KEYWORD")) eventType else "WEBSITE"
    offlineDao?.insertBlockedEvent(
      OfflineBlockedEventEntity(
        id = id,
        childId = childId,
        eventType = validType,
        target = target.ifBlank { "unknown" }.take(300),
        reason = reason.ifBlank { "Policy blocked" }.take(200),
        capturedAtMillis = capturedAtMillis,
        synced = false,
      )
    )
    if (!isNetworkAvailable || auth.currentUser == null) {
      return Result.success(id)
    }
    return pushBlockedEventToFirestore(id, childId, validType, target, reason, capturedAtMillis)
      .onSuccess { offlineDao?.markBlockedEventSynced(id) }
      .map { id }
  }

  private suspend fun pushBlockedEventToFirestore(
    id: String,
    childId: String,
    eventType: String,
    target: String,
    reason: String,
    capturedAtMillis: Long,
  ): Result<Unit> {
    val uid = requireUserId()
    val docRef = childRef(uid, childId).collection("blocked_events").document(id)
    val payload =
      mapOf(
        "userId" to uid,
        "eventType" to eventType,
        "target" to target.ifBlank { "unknown" }.take(300),
        "reason" to reason.ifBlank { "Blocked by KidGuard" }.take(200),
        "capturedAtMillis" to capturedAtMillis,
        "createdAt" to FieldValue.serverTimestamp(),
      )
    return try {
      docRef.set(payload).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, docRef.path, auth)
      Result.failure(e)
    }
  }

  fun observeCheckIns(userId: String, childId: String): Flow<List<DeviceCheckIn>> =
    childRef(userId, childId)
      .collection("checkins")
      .orderBy("capturedAtMillis", Query.Direction.DESCENDING)
      .limit(30)
      .snapshots()
      .map { it.toObjects(DeviceCheckIn::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
      .catch { error ->
        if (auth.currentUser?.uid == userId) {
          handleFirestoreError(error, OperationType.LIST, "users/$userId/children/$childId/checkins", auth)
        }
        throw error
      }

  suspend fun saveCheckInOfflineFirst(
    childId: String,
    channel: String,
    status: String,
    summary: String,
    audioLevelDb: Double? = null,
    previewBase64: String? = null,
    foregroundApp: String? = null,
    isNetworkAvailable: Boolean,
    capturedAtMillis: Long = System.currentTimeMillis(),
  ): Result<String> {
    val id = "chk_${capturedAtMillis}_${UUID.randomUUID().toString().take(6)}"
    val validChannel = if (channel in setOf("CAMERA", "MIC", "SCREEN")) channel else "CAMERA"
    val validStatus = if (status in setOf("ACTIVE", "CAPTURED", "REVOKED")) status else "CAPTURED"
    val safePreview = previewBase64?.take(195000)
    offlineDao?.insertCheckIn(
      OfflineCheckInEntity(
        id = id,
        childId = childId,
        channel = validChannel,
        status = validStatus,
        summary = summary.take(300),
        audioLevelDb = audioLevelDb,
        previewBase64 = safePreview,
        foregroundApp = foregroundApp?.take(150),
        capturedAtMillis = capturedAtMillis,
        synced = false,
      )
    )
    if (!isNetworkAvailable || auth.currentUser == null) {
      return Result.success(id)
    }
    return pushCheckInToFirestore(
        id = id,
        childId = childId,
        channel = validChannel,
        status = validStatus,
        summary = summary,
        audioLevelDb = audioLevelDb,
        previewBase64 = safePreview,
        foregroundApp = foregroundApp,
        capturedAtMillis = capturedAtMillis,
      )
      .onSuccess { offlineDao?.markCheckInSynced(id) }
      .map { id }
  }

  private suspend fun pushCheckInToFirestore(
    id: String,
    childId: String,
    channel: String,
    status: String,
    summary: String,
    audioLevelDb: Double?,
    previewBase64: String?,
    foregroundApp: String?,
    capturedAtMillis: Long,
  ): Result<Unit> {
    val uid = requireUserId()
    val docRef = childRef(uid, childId).collection("checkins").document(id)
    val payload =
      mutableMapOf<String, Any>(
        "userId" to uid,
        "channel" to channel,
        "status" to status,
        "summary" to summary.take(300),
        "capturedAtMillis" to capturedAtMillis,
        "createdAt" to FieldValue.serverTimestamp(),
      )
    audioLevelDb?.let { payload["audioLevelDb"] = it.coerceIn(0.0, 160.0) }
    previewBase64?.let { payload["previewBase64"] = it.take(195000) }
    foregroundApp?.let { payload["foregroundApp"] = it.take(150) }

    return try {
      docRef.set(payload).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, docRef.path, auth)
      Result.failure(e)
    }
  }

  fun observeBlockedDomains(userId: String, childId: String): Flow<List<BlockedDomainRule>> =
    childRef(userId, childId)
      .collection("blocked_domains")
      .snapshots()
      .map { snapshot ->
        snapshot
          .toObjects(BlockedDomainRule::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
          .sortedBy { it.domain.lowercase() }
      }
      .catch { error ->
        if (auth.currentUser?.uid == userId) {
          handleFirestoreError(error, OperationType.LIST, "users/$userId/children/$childId/blocked_domains", auth)
        }
        throw error
      }

  suspend fun addBlockedDomain(
    childId: String,
    domain: String,
    category: String = "CUSTOM",
  ): Result<Unit> {
    val uid = requireUserId()
    val cleaned = domain.trim().lowercase().take(200)
    if (cleaned.isBlank()) return Result.failure(IllegalArgumentException("Domain cannot be empty"))
    val id = "dom_${UUID.randomUUID().toString().take(8)}"
    val docRef = childRef(uid, childId).collection("blocked_domains").document(id)
    val payload =
      mapOf(
        "userId" to uid,
        "domain" to cleaned,
        "category" to category.take(50),
        "isEnabled" to true,
        "createdAt" to FieldValue.serverTimestamp(),
      )
    return try {
      docRef.set(payload).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, docRef.path, auth)
      Result.failure(e)
    }
  }

  suspend fun deleteBlockedDomain(childId: String, domainId: String): Result<Unit> {
    val uid = requireUserId()
    val docRef = childRef(uid, childId).collection("blocked_domains").document(domainId)
    return try {
      docRef.delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.DELETE, docRef.path, auth)
      Result.failure(e)
    }
  }

  /**
   * Flushes all locally queued Room items (captured while offline) to Firestore
   * as soon as internet connectivity is restored.
   */
  suspend fun flushOfflineQueue(): Result<Int> {
    val dao = offlineDao ?: return Result.success(0)
    if (auth.currentUser == null) return Result.success(0)
    var syncedCount = 0

    dao.getPendingLocations().forEach { loc ->
      pushLocationToFirestore(
          id = loc.id,
          childId = loc.childId,
          latitude = loc.latitude,
          longitude = loc.longitude,
          accuracyMeters = loc.accuracyMeters,
          address = loc.address,
          capturedAtMillis = loc.capturedAtMillis,
        )
        .onSuccess {
          dao.markLocationSynced(loc.id)
          syncedCount++
        }
    }

    dao.getPendingNotifications().forEach { ntf ->
      pushNotificationToFirestore(
          id = ntf.id,
          childId = ntf.childId,
          packageName = ntf.packageName,
          appName = ntf.appName,
          title = ntf.title,
          content = ntf.content,
          flaggedContent = ntf.flaggedContent,
          capturedAtMillis = ntf.capturedAtMillis,
          syncedFromOffline = true,
        )
        .onSuccess {
          dao.markNotificationSynced(ntf.id)
          syncedCount++
        }
    }

    dao.getPendingCallLogs().forEach { call ->
      pushCallLogToFirestore(
          id = call.id,
          childId = call.childId,
          phoneNumber = call.phoneNumber,
          contactName = call.contactName,
          callType = call.callType,
          durationSeconds = call.durationSeconds,
          capturedAtMillis = call.capturedAtMillis,
          syncedFromOffline = true,
        )
        .onSuccess {
          dao.markCallLogSynced(call.id)
          syncedCount++
        }
    }

    dao.getPendingBlockedEvents().forEach { evt ->
      pushBlockedEventToFirestore(
          id = evt.id,
          childId = evt.childId,
          eventType = evt.eventType,
          target = evt.target,
          reason = evt.reason,
          capturedAtMillis = evt.capturedAtMillis,
        )
        .onSuccess {
          dao.markBlockedEventSynced(evt.id)
          syncedCount++
        }
    }

    dao.getPendingCheckIns().forEach { chk ->
      pushCheckInToFirestore(
          id = chk.id,
          childId = chk.childId,
          channel = chk.channel,
          status = chk.status,
          summary = chk.summary,
          audioLevelDb = chk.audioLevelDb,
          previewBase64 = chk.previewBase64,
          foregroundApp = chk.foregroundApp,
          capturedAtMillis = chk.capturedAtMillis,
        )
        .onSuccess {
          dao.markCheckInSynced(chk.id)
          syncedCount++
        }
    }

    return Result.success(syncedCount)
  }
}
