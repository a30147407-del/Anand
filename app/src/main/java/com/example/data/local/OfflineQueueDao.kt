package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

data class OfflineSyncSummary(
  val pendingNotifications: Int = 0,
  val pendingCallLogs: Int = 0,
  val pendingLocations: Int = 0,
  val pendingBlockedEvents: Int = 0,
  val pendingCheckIns: Int = 0,
) {
  val totalPending: Int
    get() =
      pendingNotifications +
        pendingCallLogs +
        pendingLocations +
        pendingBlockedEvents +
        pendingCheckIns
}

@Dao
interface OfflineQueueDao {
  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertNotification(item: OfflineNotificationEntity)

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertCallLog(item: OfflineCallLogEntity)

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertLocation(item: OfflineLocationEntity)

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertBlockedEvent(item: OfflineBlockedEventEntity)

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertCheckIn(item: OfflineCheckInEntity)

  @Query("SELECT * FROM offline_notifications WHERE synced = 0 ORDER BY capturedAtMillis ASC")
  suspend fun getPendingNotifications(): List<OfflineNotificationEntity>

  @Query("SELECT * FROM offline_call_logs WHERE synced = 0 ORDER BY capturedAtMillis ASC")
  suspend fun getPendingCallLogs(): List<OfflineCallLogEntity>

  @Query("SELECT * FROM offline_locations WHERE synced = 0 ORDER BY capturedAtMillis ASC")
  suspend fun getPendingLocations(): List<OfflineLocationEntity>

  @Query("SELECT * FROM offline_blocked_events WHERE synced = 0 ORDER BY capturedAtMillis ASC")
  suspend fun getPendingBlockedEvents(): List<OfflineBlockedEventEntity>

  @Query("SELECT * FROM offline_checkins WHERE synced = 0 ORDER BY capturedAtMillis ASC")
  suspend fun getPendingCheckIns(): List<OfflineCheckInEntity>

  @Query("UPDATE offline_notifications SET synced = 1 WHERE id = :id")
  suspend fun markNotificationSynced(id: String)

  @Query("UPDATE offline_call_logs SET synced = 1 WHERE id = :id")
  suspend fun markCallLogSynced(id: String)

  @Query("UPDATE offline_locations SET synced = 1 WHERE id = :id")
  suspend fun markLocationSynced(id: String)

  @Query("UPDATE offline_blocked_events SET synced = 1 WHERE id = :id")
  suspend fun markBlockedEventSynced(id: String)

  @Query("UPDATE offline_checkins SET synced = 1 WHERE id = :id")
  suspend fun markCheckInSynced(id: String)

  @Query("SELECT * FROM offline_notifications WHERE childId = :childId ORDER BY capturedAtMillis DESC LIMIT 100")
  fun observeLocalNotifications(childId: String): Flow<List<OfflineNotificationEntity>>

  @Query("SELECT * FROM offline_call_logs WHERE childId = :childId ORDER BY capturedAtMillis DESC LIMIT 100")
  fun observeLocalCallLogs(childId: String): Flow<List<OfflineCallLogEntity>>

  @Query("SELECT * FROM offline_locations WHERE childId = :childId ORDER BY capturedAtMillis DESC LIMIT 50")
  fun observeLocalLocations(childId: String): Flow<List<OfflineLocationEntity>>

  @Query("SELECT * FROM offline_blocked_events WHERE childId = :childId ORDER BY capturedAtMillis DESC LIMIT 50")
  fun observeLocalBlockedEvents(childId: String): Flow<List<OfflineBlockedEventEntity>>

  @Query("SELECT COUNT(*) FROM offline_notifications WHERE synced = 0")
  fun observePendingNotificationCount(): Flow<Int>

  @Query("SELECT COUNT(*) FROM offline_call_logs WHERE synced = 0")
  fun observePendingCallLogCount(): Flow<Int>

  @Query("SELECT COUNT(*) FROM offline_locations WHERE synced = 0")
  fun observePendingLocationCount(): Flow<Int>

  @Query("SELECT COUNT(*) FROM offline_blocked_events WHERE synced = 0")
  fun observePendingBlockedCount(): Flow<Int>

  @Query("SELECT COUNT(*) FROM offline_checkins WHERE synced = 0")
  fun observePendingCheckInCount(): Flow<Int>

  fun observeSyncSummary(): Flow<OfflineSyncSummary> =
    combine(
      observePendingNotificationCount(),
      observePendingCallLogCount(),
      observePendingLocationCount(),
      observePendingBlockedCount(),
      observePendingCheckInCount(),
    ) { notifs, calls, locs, blocked, checkins ->
      OfflineSyncSummary(
        pendingNotifications = notifs,
        pendingCallLogs = calls,
        pendingLocations = locs,
        pendingBlockedEvents = blocked,
        pendingCheckIns = checkins,
      )
    }
}
