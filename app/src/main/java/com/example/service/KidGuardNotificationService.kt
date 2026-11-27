package com.example.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.data.local.AppPreferencesStore
import com.example.data.local.DeviceRole
import com.example.data.local.KidGuardDatabase
import com.example.data.repository.ContentFilterEngine
import com.example.data.repository.KidGuardRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class KidGuardNotificationService : NotificationListenerService() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private lateinit var repository: KidGuardRepository
  private lateinit var prefs: AppPreferencesStore
  private lateinit var networkMonitor: NetworkMonitor

  override fun onCreate() {
    super.onCreate()
    val dao = KidGuardDatabase.getInstance(this).offlineQueueDao()
    repository = KidGuardRepository(this, dao)
    prefs = AppPreferencesStore(this)
    networkMonitor = NetworkMonitor(this)
  }

  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    if (sbn == null) return
    if (sbn.packageName == packageName) return
    val extras = sbn.notification?.extras ?: return
    if ((sbn.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
    val text =
      (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
          ?: extras.getCharSequence(Notification.EXTRA_TEXT))
        ?.toString()
        ?.trim()
        .orEmpty()

    if (title.isBlank() && text.isBlank()) return

    val appName =
      try {
        val ai = packageManager.getApplicationInfo(sbn.packageName, 0)
        packageManager.getApplicationLabel(ai).toString()
      } catch (_: Exception) {
        sbn.packageName
      }

    scope.launch {
      val role = prefs.deviceRole.first()
      if (role != DeviceRole.CHILD) return@launch
      val childId = prefs.activeChildId.first() ?: return@launch
      val policy = prefs.cachedFilterPolicy.first()
      val flagged =
        ContentFilterEngine.containsFlaggedNotificationText(
          title = title,
          content = text,
          child = policy.toChildDeviceStub(),
          customRules = policy.toBlockedDomainRules(),
        )
      repository.saveNotificationOfflineFirst(
        childId = childId,
        packageName = sbn.packageName,
        appName = appName,
        title = title.ifBlank { appName },
        content = text,
        flaggedContent = flagged,
        isNetworkAvailable = networkMonitor.checkCurrentConnectivity(),
        capturedAtMillis = sbn.postTime.takeIf { it > 0 } ?: System.currentTimeMillis(),
      )
    }
  }

  override fun onDestroy() {
    super.onDestroy()
    networkMonitor.unregister()
    scope.cancel()
  }
}
