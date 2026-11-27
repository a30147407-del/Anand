package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.data.model.BlockedDomainRule
import com.example.data.model.ChildDevice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Database(
  entities =
    [
      OfflineNotificationEntity::class,
      OfflineCallLogEntity::class,
      OfflineLocationEntity::class,
      OfflineBlockedEventEntity::class,
      OfflineCheckInEntity::class,
    ],
  version = 1,
  exportSchema = false,
)
abstract class KidGuardDatabase : RoomDatabase() {
  abstract fun offlineQueueDao(): OfflineQueueDao

  companion object {
    @Volatile private var INSTANCE: KidGuardDatabase? = null

    fun getInstance(context: Context): KidGuardDatabase {
      return INSTANCE
        ?: synchronized(this) {
          val instance =
            Room.databaseBuilder(
                context.applicationContext,
                KidGuardDatabase::class.java,
                "kidguard_offline.db",
              )
              .fallbackToDestructiveMigration(dropAllTables = true)
              .build()
          INSTANCE = instance
          instance
        }
    }
  }
}

private val Context.kidGuardDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "kidguard_prefs")

enum class DeviceRole(val value: String) {
  PARENT("PARENT"),
  CHILD("CHILD");

  companion object {
    fun fromString(raw: String?): DeviceRole =
      entries.firstOrNull { it.value == raw } ?: PARENT
  }
}

data class CachedFilterPolicy(
  val enabled: Boolean = true,
  val blockAdult: Boolean = true,
  val blockGambling: Boolean = true,
  val blockViolence: Boolean = true,
  val blockSocial: Boolean = false,
  val customDomains: Set<String> = emptySet(),
) {
  fun toChildDeviceStub(): ChildDevice =
    ChildDevice(
      contentFilterEnabled = enabled,
      blockAdult = blockAdult,
      blockGambling = blockGambling,
      blockViolence = blockViolence,
      blockSocial = blockSocial,
    )

  fun toBlockedDomainRules(): List<BlockedDomainRule> =
    customDomains.map { BlockedDomainRule(domain = it, category = "CUSTOM", isEnabled = true) }
}

class AppPreferencesStore(private val context: Context) {
  private val dataStore = context.applicationContext.kidGuardDataStore

  val deviceRole: Flow<DeviceRole> =
    dataStore.data.map { prefs -> DeviceRole.fromString(prefs[KEY_DEVICE_ROLE]) }

  val activeChildId: Flow<String?> =
    dataStore.data.map { prefs -> prefs[KEY_ACTIVE_CHILD_ID] }

  val lastCallLogSyncMillis: Flow<Long> =
    dataStore.data.map { prefs -> prefs[KEY_LAST_CALL_SYNC] ?: 0L }

  val safeDnsEnabled: Flow<Boolean> =
    dataStore.data.map { prefs -> prefs[KEY_SAFE_DNS_ENABLED] ?: false }

  val parentPin: Flow<String> =
    dataStore.data.map { prefs -> prefs[KEY_PARENT_PIN] ?: "1234" }

  val cachedFilterPolicy: Flow<CachedFilterPolicy> =
    dataStore.data.map { prefs ->
      CachedFilterPolicy(
        enabled = prefs[KEY_FILTER_ENABLED] ?: true,
        blockAdult = prefs[KEY_FILTER_ADULT] ?: true,
        blockGambling = prefs[KEY_FILTER_GAMBLING] ?: true,
        blockViolence = prefs[KEY_FILTER_VIOLENCE] ?: true,
        blockSocial = prefs[KEY_FILTER_SOCIAL] ?: false,
        customDomains = prefs[KEY_FILTER_DOMAINS] ?: emptySet(),
      )
    }

  val cachedBlockedAppPackages: Flow<Set<String>> =
    dataStore.data.map { prefs -> prefs[KEY_BLOCKED_APP_PACKAGES] ?: emptySet() }

  suspend fun setDeviceRole(role: DeviceRole) {
    dataStore.edit { it[KEY_DEVICE_ROLE] = role.value }
  }

  suspend fun setActiveChildId(childId: String) {
    dataStore.edit { it[KEY_ACTIVE_CHILD_ID] = childId }
  }

  suspend fun setLastCallLogSyncMillis(millis: Long) {
    dataStore.edit { it[KEY_LAST_CALL_SYNC] = millis }
  }

  suspend fun setSafeDnsEnabled(enabled: Boolean) {
    dataStore.edit { it[KEY_SAFE_DNS_ENABLED] = enabled }
  }

  suspend fun setParentPin(pin: String) {
    dataStore.edit { it[KEY_PARENT_PIN] = pin }
  }

  suspend fun updateCachedFilterPolicy(
    child: ChildDevice,
    domains: List<BlockedDomainRule>,
  ) {
    dataStore.edit { prefs ->
      prefs[KEY_FILTER_ENABLED] = child.contentFilterEnabled
      prefs[KEY_FILTER_ADULT] = child.blockAdult
      prefs[KEY_FILTER_GAMBLING] = child.blockGambling
      prefs[KEY_FILTER_VIOLENCE] = child.blockViolence
      prefs[KEY_FILTER_SOCIAL] = child.blockSocial
      prefs[KEY_FILTER_DOMAINS] =
        domains.filter { it.isEnabled && it.domain.isNotBlank() }.map { it.domain.trim().lowercase() }.toSet()
    }
  }

  suspend fun updateCachedBlockedApps(packages: Set<String>) {
    dataStore.edit { it[KEY_BLOCKED_APP_PACKAGES] = packages }
  }

  private companion object {
    val KEY_DEVICE_ROLE = stringPreferencesKey("device_role")
    val KEY_ACTIVE_CHILD_ID = stringPreferencesKey("active_child_id")
    val KEY_LAST_CALL_SYNC = longPreferencesKey("last_call_sync_millis")
    val KEY_SAFE_DNS_ENABLED = booleanPreferencesKey("safe_dns_enabled")
    val KEY_PARENT_PIN = stringPreferencesKey("parent_pin")
    val KEY_FILTER_ENABLED = booleanPreferencesKey("filter_enabled")
    val KEY_FILTER_ADULT = booleanPreferencesKey("filter_adult")
    val KEY_FILTER_GAMBLING = booleanPreferencesKey("filter_gambling")
    val KEY_FILTER_VIOLENCE = booleanPreferencesKey("filter_violence")
    val KEY_FILTER_SOCIAL = booleanPreferencesKey("filter_social")
    val KEY_FILTER_DOMAINS = stringSetPreferencesKey("filter_domains")
    val KEY_BLOCKED_APP_PACKAGES = stringSetPreferencesKey("blocked_app_packages")
  }
}
