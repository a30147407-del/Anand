package com.example.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppPreferencesStore
import com.example.data.local.DeviceRole
import com.example.data.local.OfflineBlockedEventEntity
import com.example.data.local.OfflineCallLogEntity
import com.example.data.local.OfflineLocationEntity
import com.example.data.local.OfflineNotificationEntity
import com.example.data.local.OfflineQueueDao
import com.example.data.local.OfflineSyncSummary
import com.example.data.model.AppRestrictionRule
import com.example.data.model.BlockedContentEvent
import com.example.data.model.BlockedDomainRule
import com.example.data.model.ChildCallLog
import com.example.data.model.ChildDevice
import com.example.data.model.ChildNotificationLog
import com.example.data.model.DeviceCheckIn
import com.example.data.model.LocationPoint
import com.example.data.repository.ContentCheckResult
import com.example.data.repository.ContentFilterEngine
import com.example.data.repository.KidGuardRepository
import com.example.service.DeviceTelemetryHelper
import com.example.service.InstalledAppUsage
import com.example.service.KidGuardMonitoringService
import com.example.service.NetworkMonitor
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

sealed interface UiState<out T> {
  data object Loading : UiState<Nothing>
  data class Success<T>(val data: T) : UiState<T>
  data class Error(val message: String) : UiState<Nothing>
}

@OptIn(ExperimentalCoroutinesApi::class)
class KidGuardViewModel(
  private val repository: KidGuardRepository,
  private val offlineDao: OfflineQueueDao,
  private val prefs: AppPreferencesStore,
  private val networkMonitor: NetworkMonitor,
  val currentUserId: String,
) : androidx.lifecycle.ViewModel() {

  val isOnline: StateFlow<Boolean> = networkMonitor.isOnline

  val deviceRole: StateFlow<DeviceRole?> =
    prefs.deviceRole
      .map<DeviceRole, DeviceRole?> { it }
      .stateIn(viewModelScope, SharingStarted.Eagerly, null)

  val parentPin: StateFlow<String> =
    prefs.parentPin.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "1234")

  val offlineSyncSummary: StateFlow<OfflineSyncSummary> =
    offlineDao
      .observeSyncSummary()
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), OfflineSyncSummary())

  private val _selectedChildId = MutableStateFlow<String?>(null)
  val selectedChildId: StateFlow<String?> = _selectedChildId.asStateFlow()

  private val _statusMessage = MutableStateFlow<String?>(null)
  val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

  private val _installedApps = MutableStateFlow<List<InstalledAppUsage>>(emptyList())
  val installedApps: StateFlow<List<InstalledAppUsage>> = _installedApps.asStateFlow()

  private val _liveMicDb = MutableStateFlow(0.0)
  val liveMicDb: StateFlow<Double> = _liveMicDb.asStateFlow()

  private val _lastUrlCheck = MutableStateFlow<ContentCheckResult?>(null)
  val lastUrlCheck: StateFlow<ContentCheckResult?> = _lastUrlCheck.asStateFlow()

  val childrenState: StateFlow<UiState<List<ChildDevice>>> =
    repository
      .observeChildren(currentUserId)
      .map<List<ChildDevice>, UiState<List<ChildDevice>>> { list ->
        if (_selectedChildId.value == null && list.isNotEmpty()) {
          val firstId = list.first().id
          _selectedChildId.value = firstId
          viewModelScope.launch { prefs.setActiveChildId(firstId) }
        }
        UiState.Success(list)
      }
      .catch { error ->
        val firestoreError =
          generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w(TAG, "Error observing children", rootError)
        emit(UiState.Error(rootError.message ?: "Failed to load child profiles"))
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

  val activeChild: StateFlow<ChildDevice?> =
    kotlinx.coroutines.flow
      .combine(childrenState, selectedChildId) { state, selectedId ->
        val list = (state as? UiState.Success)?.data.orEmpty()
        list.firstOrNull { it.id == selectedId } ?: list.firstOrNull()
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

  val locations: StateFlow<List<LocationPoint>> =
    selectedChildStream { childId -> repository.observeLocations(currentUserId, childId) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val appRules: StateFlow<List<AppRestrictionRule>> =
    selectedChildStream { childId -> repository.observeAppRules(currentUserId, childId) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val notifications: StateFlow<List<ChildNotificationLog>> =
    selectedChildStream { childId -> repository.observeNotifications(currentUserId, childId) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val callLogs: StateFlow<List<ChildCallLog>> =
    selectedChildStream { childId -> repository.observeCallLogs(currentUserId, childId) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val blockedEvents: StateFlow<List<BlockedContentEvent>> =
    selectedChildStream { childId -> repository.observeBlockedEvents(currentUserId, childId) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val checkIns: StateFlow<List<DeviceCheckIn>> =
    selectedChildStream { childId -> repository.observeCheckIns(currentUserId, childId) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val blockedDomains: StateFlow<List<BlockedDomainRule>> =
    selectedChildStream { childId -> repository.observeBlockedDomains(currentUserId, childId) }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val localNotifications: StateFlow<List<OfflineNotificationEntity>> =
    selectedChildId
      .flatMapLatest { id ->
        if (id.isNullOrBlank()) flowOf(emptyList()) else offlineDao.observeLocalNotifications(id)
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val localCallLogs: StateFlow<List<OfflineCallLogEntity>> =
    selectedChildId
      .flatMapLatest { id ->
        if (id.isNullOrBlank()) flowOf(emptyList()) else offlineDao.observeLocalCallLogs(id)
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val localLocations: StateFlow<List<OfflineLocationEntity>> =
    selectedChildId
      .flatMapLatest { id ->
        if (id.isNullOrBlank()) flowOf(emptyList()) else offlineDao.observeLocalLocations(id)
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val localBlockedEvents: StateFlow<List<OfflineBlockedEventEntity>> =
    selectedChildId
      .flatMapLatest { id ->
        if (id.isNullOrBlank()) flowOf(emptyList()) else offlineDao.observeLocalBlockedEvents(id)
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  init {
    // Auto-flush offline queue whenever internet connectivity returns
    viewModelScope.launch {
      isOnline.collect { online ->
        if (online) {
          val flushed = repository.flushOfflineQueue().getOrDefault(0)
          if (flushed > 0) {
            _statusMessage.value = "Internet restored: synced $flushed offline items to parent."
          }
        }
      }
    }

    // Keep cached filter policy in sync for SafeDNS VPN & NotificationListenerService
    viewModelScope.launch {
      kotlinx.coroutines.flow.combine(activeChild, blockedDomains) { child, domains ->
        child to domains
      }.collect { (child, domains) ->
        if (child != null) {
          prefs.updateCachedFilterPolicy(child, domains)
        }
      }
    }

    // Keep cached blocked/over-limit app packages in sync for KidGuardMonitoringService
    viewModelScope.launch {
      appRules.collect { rules ->
        val blocked =
          rules
            .filter {
              it.isBlocked || (it.dailyLimitMinutes > 0 && it.usedMinutesToday >= it.dailyLimitMinutes)
            }
            .map { it.packageName }
            .toSet()
        prefs.updateCachedBlockedApps(blocked)
      }
    }
  }

  private fun <T> selectedChildStream(block: (String) -> Flow<List<T>>): Flow<List<T>> {
    return selectedChildId.flatMapLatest { childId ->
      if (childId.isNullOrBlank()) {
        flowOf(emptyList())
      } else {
        block(childId).catch { error ->
          val firestoreError =
            generateSequence(error) { it.cause }
              .filterIsInstance<FirebaseFirestoreException>()
              .firstOrNull()
          if (firestoreError == null && error is CancellationException) throw error
          Log.w(TAG, "Stream error for child=$childId", firestoreError ?: error)
          emit(emptyList())
        }
      }
    }
  }

  fun ensureAccountInitialized(displayName: String, email: String) {
    viewModelScope.launch { repository.ensureFamilyAccount(displayName, email) }
  }

  fun clearStatusMessage() {
    _statusMessage.value = null
  }

  fun showMessage(message: String) {
    _statusMessage.value = message
  }

  fun selectChild(childId: String) {
    _selectedChildId.value = childId
    viewModelScope.launch { prefs.setActiveChildId(childId) }
  }

  fun switchRole(role: DeviceRole, context: Context) {
    viewModelScope.launch {
      prefs.setDeviceRole(role)
      if (role == DeviceRole.CHILD) {
        KidGuardMonitoringService.start(context)
        _statusMessage.value = "Child Companion Mode active with transparent notification."
      } else {
        KidGuardMonitoringService.stop(context)
        _statusMessage.value = "Switched to Parent Dashboard."
      }
    }
  }

  fun updateParentPin(newPin: String) {
    if (newPin.length == 4 && newPin.all { it.isDigit() }) {
      viewModelScope.launch {
        prefs.setParentPin(newPin)
        _statusMessage.value = "Parent PIN updated."
      }
    }
  }

  fun createChildProfile(name: String, dailyLimitMinutes: Int) {
    viewModelScope.launch {
      repository
        .createChildProfile(name = name, dailyScreenLimitMinutes = dailyLimitMinutes)
        .onSuccess { newId ->
          selectChild(newId)
          _statusMessage.value = "Child profile '$name' added."
        }
        .onFailure { _statusMessage.value = it.localizedMessage ?: "Failed to add child profile" }
    }
  }

  fun updateContentFilter(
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
  ) {
    val childId = activeChild.value?.id ?: return
    viewModelScope.launch {
      repository.updateChildPolicy(
        childId = childId,
        contentFilterEnabled = contentFilterEnabled,
        blockAdult = blockAdult,
        blockGambling = blockGambling,
        blockViolence = blockViolence,
        blockSocial = blockSocial,
        dailyScreenLimitMinutes = dailyScreenLimitMinutes,
        safeZoneRadiusMeters = safeZoneRadiusMeters,
        safeZoneLat = safeZoneLat,
        safeZoneLng = safeZoneLng,
        activeCheckInRequest = activeCheckInRequest,
      )
    }
  }

  fun addBlockedDomain(domain: String, category: String = "CUSTOM") {
    val childId = activeChild.value?.id ?: return
    viewModelScope.launch {
      repository
        .addBlockedDomain(childId, domain, category)
        .onSuccess { _statusMessage.value = "Blocked '$domain'" }
        .onFailure { _statusMessage.value = it.localizedMessage ?: "Could not add rule" }
    }
  }

  fun deleteBlockedDomain(domainId: String) {
    val childId = activeChild.value?.id ?: return
    viewModelScope.launch { repository.deleteBlockedDomain(childId, domainId) }
  }

  fun evaluateAndRecordUrl(url: String) {
    val child = activeChild.value
    val result = ContentFilterEngine.evaluateUrlOrDomain(url, child, blockedDomains.value)
    _lastUrlCheck.value = result
    if (result.isBlocked && child != null) {
      viewModelScope.launch {
        repository.saveBlockedEventOfflineFirst(
          childId = child.id,
          eventType = "WEBSITE",
          target = url.trim(),
          reason = result.reason,
          isNetworkAvailable = isOnline.value,
        )
      }
    }
  }

  fun refreshInstalledApps(context: Context) {
    viewModelScope.launch {
      _installedApps.value = DeviceTelemetryHelper.getInstalledAppsWithUsage(context)
    }
  }

  fun upsertAppRule(
    packageName: String,
    appName: String,
    isBlocked: Boolean,
    dailyLimitMinutes: Int,
    usedMinutesToday: Int,
  ) {
    val childId = activeChild.value?.id ?: return
    viewModelScope.launch {
      repository
        .upsertAppRule(
          childId = childId,
          packageName = packageName,
          appName = appName,
          isBlocked = isBlocked,
          dailyLimitMinutes = dailyLimitMinutes,
          usedMinutesToday = usedMinutesToday,
        )
        .onSuccess {
          if (isBlocked || (dailyLimitMinutes > 0 && usedMinutesToday >= dailyLimitMinutes)) {
            repository.saveBlockedEventOfflineFirst(
              childId = childId,
              eventType = "APP_LIMIT",
              target = appName,
              reason =
                if (isBlocked) "App blocked by parent"
                else "Daily limit reached ($usedMinutesToday/${dailyLimitMinutes}m)",
              isNetworkAvailable = isOnline.value,
            )
          }
          _statusMessage.value = "Updated rule for $appName"
        }
    }
  }

  fun syncCallLogsNow(context: Context) {
    val childId = activeChild.value?.id ?: return
    viewModelScope.launch {
      val synced =
        DeviceTelemetryHelper.syncDeviceCallLogs(
          context = context,
          repository = repository,
          childId = childId,
          prefs = prefs,
          isOnline = isOnline.value,
        )
      _statusMessage.value =
        when {
          synced == 0 -> "No new device call logs to sync."
          isOnline.value -> "Synced $synced new call log(s)."
          else -> "Offline: saved $synced call log(s) locally for sync."
        }
    }
  }

  fun recordLocationNow(
    context: Context,
    latitude: Double,
    longitude: Double,
    accuracyMeters: Double,
  ) {
    val childId = activeChild.value?.id ?: return
    viewModelScope.launch {
      val address = DeviceTelemetryHelper.reverseGeocode(context, latitude, longitude)
      val battery = DeviceTelemetryHelper.getBatteryLevel(context)
      repository.recordLocationOfflineFirst(
        childId = childId,
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = accuracyMeters,
        address = address,
        isNetworkAvailable = isOnline.value,
        batteryLevel = battery,
      )
      _statusMessage.value =
        if (isOnline.value) "Location updated: $address"
        else "Offline: location saved locally ($address)"
    }
  }

  fun captureCustomNotificationSample(title: String, content: String, appName: String) {
    val child = activeChild.value ?: return
    viewModelScope.launch {
      val flagged =
        ContentFilterEngine.containsFlaggedNotificationText(
          title = title,
          content = content,
          child = child,
          customRules = blockedDomains.value,
        )
      repository.saveNotificationOfflineFirst(
        childId = child.id,
        packageName = "com.example.message",
        appName = appName,
        title = title,
        content = content,
        flaggedContent = flagged,
        isNetworkAvailable = isOnline.value,
      )
      _statusMessage.value =
        if (isOnline.value) "Notification logged & synced."
        else "Offline: notification saved locally in app."
    }
  }

  fun submitBitmapCheckIn(
    channel: String,
    bitmap: Bitmap,
    summary: String,
    foregroundApp: String? = null,
  ) {
    val childId = activeChild.value?.id ?: return
    viewModelScope.launch {
      val base64 =
        withContext(Dispatchers.Default) {
          val maxDim = 480f
          val scale = minOf(maxDim / bitmap.width, maxDim / bitmap.height, 1f)
          val scaled =
            if (scale < 1f) {
              Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true,
              )
            } else {
              bitmap
            }
          val baos = ByteArrayOutputStream()
          scaled.compress(Bitmap.CompressFormat.JPEG, 60, baos)
          Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        }

      repository.saveCheckInOfflineFirst(
        childId = childId,
        channel = channel,
        status = "CAPTURED",
        summary = summary,
        previewBase64 = base64,
        foregroundApp = foregroundApp,
        isNetworkAvailable = isOnline.value,
      )
      repository.updateChildPolicy(childId = childId, activeCheckInRequest = "none")
      _statusMessage.value =
        if (isOnline.value) "$channel check-in shared with parent."
        else "Offline: $channel check-in saved locally."
    }
  }

  fun updateLiveMicDb(db: Double) {
    _liveMicDb.value = db
  }

  fun submitMicCheckIn(avgDb: Double, durationSec: Int) {
    val childId = activeChild.value?.id ?: return
    viewModelScope.launch {
      repository.saveCheckInOfflineFirst(
        childId = childId,
        channel = "MIC",
        status = "CAPTURED",
        summary = "Ambient safety audio check-in (${durationSec}s, avg ${"%.1f".format(avgDb)} dB)",
        audioLevelDb = avgDb,
        isNetworkAvailable = isOnline.value,
      )
      repository.updateChildPolicy(childId = childId, activeCheckInRequest = "none")
      _statusMessage.value =
        if (isOnline.value) "Mic safety check-in synced."
        else "Offline: mic check-in saved locally."
    }
  }

  fun flushOfflineQueueNow() {
    viewModelScope.launch {
      if (!isOnline.value) {
        _statusMessage.value = "No internet right now. Items stay safely saved in app."
        return@launch
      }
      val count = repository.flushOfflineQueue().getOrDefault(0)
      _statusMessage.value =
        if (count > 0) "Synced $count queued item(s) to parent."
        else "All local records are already synced."
    }
  }

  override fun onCleared() {
    super.onCleared()
    networkMonitor.unregister()
  }

  private companion object {
    const val TAG = "KidGuardVM"
  }
}
