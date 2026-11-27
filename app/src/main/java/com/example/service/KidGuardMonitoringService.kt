package com.example.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.AppPreferencesStore
import com.example.data.local.DeviceRole
import com.example.data.local.KidGuardDatabase
import com.example.data.repository.KidGuardRepository
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class KidGuardMonitoringService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private lateinit var repository: KidGuardRepository
  private lateinit var prefs: AppPreferencesStore
  private lateinit var networkMonitor: NetworkMonitor
  private var syncJob: Job? = null
  private var monitorJob: Job? = null
  private val lastRestrictedAlertByPkg = mutableMapOf<String, Long>()

  override fun onCreate() {
    super.onCreate()
    val dao = KidGuardDatabase.getInstance(this).offlineQueueDao()
    repository = KidGuardRepository(this, dao)
    prefs = AppPreferencesStore(this)
    networkMonitor = NetworkMonitor(this)
    createNotificationChannel()
    startForegroundWithNotification(includeMediaProjection = false)
    observeConnectivityForAutoSync()
    startPeriodicMonitoring()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP -> {
        stopSelf()
        return START_NOT_STICKY
      }
      ACTION_START_PROJECTION -> {
        startForegroundWithNotification(includeMediaProjection = true)
        projectionFgsReady?.complete(Unit)
      }
      ACTION_RELEASE_PROJECTION -> {
        scope.launch {
          val role = prefs.deviceRole.first()
          if (role != DeviceRole.CHILD) {
            stopSelf()
          } else {
            startForegroundWithNotification(includeMediaProjection = false)
          }
        }
      }
    }
    return START_STICKY
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = getSystemService(NotificationManager::class.java)
      val channel =
        NotificationChannel(
          CHANNEL_ID,
          getString(R.string.monitoring_channel_name),
          NotificationManager.IMPORTANCE_LOW,
        )
          .apply { description = getString(R.string.monitoring_channel_desc) }
      manager.createNotificationChannel(channel)
    }
  }

  private fun startForegroundWithNotification(includeMediaProjection: Boolean) {
    val openIntent =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    val notification: Notification =
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(getString(R.string.monitoring_notification_title))
        .setContentText(getString(R.string.monitoring_notification_text))
        .setOngoing(true)
        .setContentIntent(openIntent)
        .build()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      val hasLocationPerm =
        DeviceTelemetryHelper.hasPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ||
          DeviceTelemetryHelper.hasPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
      var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
      if (hasLocationPerm) {
        types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
      }
      if (includeMediaProjection) {
        types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
      }
      startForeground(NOTIFICATION_ID, notification, types)
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }
  }

  private fun observeConnectivityForAutoSync() {
    syncJob =
      scope.launch {
        networkMonitor.isOnline.collect { online ->
          if (online) {
            repository.flushOfflineQueue()
          }
        }
      }
  }

  @SuppressLint("MissingPermission")
  private fun startPeriodicMonitoring() {
    val fusedClient = LocationServices.getFusedLocationProviderClient(this)
    monitorJob =
      scope.launch {
        while (isActive) {
          val role = prefs.deviceRole.first()
          val childId = prefs.activeChildId.first()
          val online = networkMonitor.checkCurrentConnectivity()

          if (role == DeviceRole.CHILD && !childId.isNullOrBlank()) {
            val batteryPct = DeviceTelemetryHelper.getBatteryLevel(this@KidGuardMonitoringService)

            // 1. Sync new Call Logs offline-first
            DeviceTelemetryHelper.syncDeviceCallLogs(
              context = this@KidGuardMonitoringService,
              repository = repository,
              childId = childId,
              prefs = prefs,
              isOnline = online,
            )

            // 2. Capture real location offline-first (with lastLocation fallback)
            val hasLocationPerm =
              DeviceTelemetryHelper.hasPermission(
                this@KidGuardMonitoringService,
                Manifest.permission.ACCESS_FINE_LOCATION,
              ) ||
                DeviceTelemetryHelper.hasPermission(
                  this@KidGuardMonitoringService,
                  Manifest.permission.ACCESS_COARSE_LOCATION,
                )

            if (hasLocationPerm) {
              try {
                val cts = CancellationTokenSource()
                val loc =
                  fusedClient
                    .getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cts.token)
                    .await() ?: fusedClient.lastLocation.await()
                if (loc != null) {
                  val address =
                    DeviceTelemetryHelper.reverseGeocode(
                      this@KidGuardMonitoringService,
                      loc.latitude,
                      loc.longitude,
                    )
                  repository.recordLocationOfflineFirst(
                    childId = childId,
                    latitude = loc.latitude,
                    longitude = loc.longitude,
                    accuracyMeters = loc.accuracy.toDouble(),
                    address = address,
                    isNetworkAvailable = online,
                    batteryLevel = batteryPct,
                  )
                } else if (online) {
                  repository.updateChildTelemetry(
                    childId = childId,
                    isOnline = true,
                    batteryLevel = batteryPct,
                    monitoringActive = true,
                  )
                }
              } catch (_: Exception) {}
            } else if (online) {
              repository.updateChildTelemetry(
                childId = childId,
                isOnline = true,
                batteryLevel = batteryPct,
                monitoringActive = true,
              )
            }

            // 3. Enforce/alert on restricted foreground apps
            val blockedPkgs = prefs.cachedBlockedAppPackages.first()
            if (blockedPkgs.isNotEmpty()) {
              val fgPkg = DeviceTelemetryHelper.getCurrentForegroundPackage(this@KidGuardMonitoringService)
              if (!fgPkg.isNullOrBlank() && fgPkg in blockedPkgs && fgPkg != packageName) {
                val now = System.currentTimeMillis()
                val lastWarn = lastRestrictedAlertByPkg[fgPkg] ?: 0L
                if (now - lastWarn >= 120_000L) {
                  lastRestrictedAlertByPkg[fgPkg] = now
                  repository.saveBlockedEventOfflineFirst(
                    childId = childId,
                    eventType = "APP_LIMIT",
                    target = fgPkg,
                    reason = "Restricted app opened on child device",
                    isNetworkAvailable = online,
                    capturedAtMillis = now,
                  )
                  showLimitWarningNotification(fgPkg)
                }
              }
            }

            if (online) {
              repository.flushOfflineQueue()
            }
          }
          delay(MONITOR_INTERVAL_MS)
        }
      }
  }

  private fun showLimitWarningNotification(pkg: String) {
    val nm = getSystemService(NotificationManager::class.java) ?: return
    val openIntent =
      PendingIntent.getActivity(
        this,
        1,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    val label =
      try {
        val ai = packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(ai).toString()
      } catch (_: Exception) {
        pkg
      }
    val notif =
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle("KidGuard App Limit Notice")
        .setContentText("$label is restricted or reached its daily limit.")
        .setAutoCancel(true)
        .setContentIntent(openIntent)
        .build()
    nm.notify(NOTIFICATION_ID + 1, notif)
  }

  override fun onDestroy() {
    super.onDestroy()
    syncJob?.cancel()
    monitorJob?.cancel()
    networkMonitor.unregister()
    scope.cancel()
  }

  companion object {
    const val CHANNEL_ID = "kidguard_monitoring"
    const val NOTIFICATION_ID = 4101
    const val ACTION_STOP = "com.example.ACTION_STOP_MONITORING"
    const val ACTION_START_PROJECTION = "com.example.ACTION_START_PROJECTION"
    const val ACTION_RELEASE_PROJECTION = "com.example.ACTION_RELEASE_PROJECTION"
    private const val MONITOR_INTERVAL_MS = 30_000L

    @Volatile private var projectionFgsReady: CompletableDeferred<Unit>? = null

    fun start(context: Context) {
      val intent = Intent(context, KidGuardMonitoringService::class.java)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    suspend fun ensureMediaProjectionForeground(context: Context) {
      val deferred = CompletableDeferred<Unit>()
      projectionFgsReady = deferred
      val intent =
        Intent(context, KidGuardMonitoringService::class.java).apply {
          action = ACTION_START_PROJECTION
        }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
      kotlinx.coroutines.withTimeoutOrNull(2500L) { deferred.await() }
    }

    fun releaseMediaProjectionForeground(context: Context) {
      val intent =
        Intent(context, KidGuardMonitoringService::class.java).apply {
          action = ACTION_RELEASE_PROJECTION
        }
      try {
        context.startService(intent)
      } catch (_: Exception) {}
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, KidGuardMonitoringService::class.java))
    }
  }
}
