package com.example.service

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import android.provider.CallLog
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.data.local.AppPreferencesStore
import com.example.data.repository.KidGuardRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale

data class InstalledAppUsage(
  val packageName: String,
  val appName: String,
  val usedMinutesToday: Int,
)

object DeviceTelemetryHelper {

  fun getBatteryLevel(context: Context): Int {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return 100
    val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    return if (pct in 0..100) pct else 100
  }

  fun hasUsageStatsPermission(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
    val mode =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        appOps.unsafeCheckOpNoThrow(
          AppOpsManager.OPSTR_GET_USAGE_STATS,
          Process.myUid(),
          context.packageName,
        )
      } else {
        @Suppress("DEPRECATION")
        appOps.checkOpNoThrow(
          AppOpsManager.OPSTR_GET_USAGE_STATS,
          Process.myUid(),
          context.packageName,
        )
      }
    return mode == AppOpsManager.MODE_ALLOWED
  }

  fun hasNotificationListenerPermission(context: Context): Boolean {
    val cn = ComponentName(context, KidGuardNotificationService::class.java)
    val flat =
      Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        ?: return false
    return flat.contains(cn.flattenToString())
  }

  fun hasPermission(context: Context, permission: String): Boolean {
    return ContextCompat.checkSelfPermission(context, permission) ==
      PackageManager.PERMISSION_GRANTED
  }

  suspend fun getInstalledAppsWithUsage(context: Context): List<InstalledAppUsage> =
    withContext(Dispatchers.IO) {
      val pm = context.packageManager
      val launcherIntent =
        Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
      val resolveInfos =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
          @Suppress("DEPRECATION") pm.queryIntentActivities(launcherIntent, 0)
        }

      val usageMap = mutableMapOf<String, Int>()
      if (hasUsageStatsPermission(context)) {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
        if (usm != null) {
          val cal =
            Calendar.getInstance().apply {
              set(Calendar.HOUR_OF_DAY, 0)
              set(Calendar.MINUTE, 0)
              set(Calendar.SECOND, 0)
              set(Calendar.MILLISECOND, 0)
            }
          val now = System.currentTimeMillis()
          val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, cal.timeInMillis, now)
          stats?.forEach { stat ->
            val mins = (stat.totalTimeInForeground / 60_000L).toInt()
            if (mins > 0) {
              usageMap[stat.packageName] = (usageMap[stat.packageName] ?: 0) + mins
            }
          }
        }
      }

      resolveInfos
        .mapNotNull { info ->
          val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
          if (pkg == context.packageName) return@mapNotNull null
          val label = info.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
          InstalledAppUsage(
            packageName = pkg,
            appName = label,
            usedMinutesToday = usageMap[pkg] ?: 0,
          )
        }
        .distinctBy { it.packageName }
        .sortedWith(
          compareByDescending<InstalledAppUsage> { it.usedMinutesToday }
            .thenBy { it.appName.lowercase() }
        )
    }

  suspend fun getCurrentForegroundPackage(context: Context): String? =
    withContext(Dispatchers.IO) {
      if (!hasUsageStatsPermission(context)) return@withContext null
      val usm =
        context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
          ?: return@withContext null
      val end = System.currentTimeMillis()
      val begin = end - 60_000L
      val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, begin, end)
      stats?.maxByOrNull { it.lastTimeUsed }?.packageName
    }

  suspend fun syncDeviceCallLogs(
    context: Context,
    repository: KidGuardRepository,
    childId: String,
    prefs: AppPreferencesStore,
    isOnline: Boolean,
  ): Int =
    withContext(Dispatchers.IO) {
      if (!hasPermission(context, Manifest.permission.READ_CALL_LOG)) return@withContext 0
      val lastSync = prefs.lastCallLogSyncMillis.first()
      var newestMillis = lastSync
      var count = 0

      val projection =
        arrayOf(
          CallLog.Calls._ID,
          CallLog.Calls.NUMBER,
          CallLog.Calls.CACHED_NAME,
          CallLog.Calls.TYPE,
          CallLog.Calls.DURATION,
          CallLog.Calls.DATE,
        )
      val selection = "${CallLog.Calls.DATE} > ?"
      val selectionArgs = arrayOf(lastSync.toString())
      val sortOrder = "${CallLog.Calls.DATE} DESC"

      try {
        context.contentResolver
          .query(CallLog.Calls.CONTENT_URI, projection, selection, selectionArgs, sortOrder)
          ?.use { cursor ->
            val idIdx = cursor.getColumnIndex(CallLog.Calls._ID)
            val numIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
            val nameIdx = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
            val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
            val durIdx = cursor.getColumnIndex(CallLog.Calls.DURATION)
            val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)

            while (cursor.moveToNext() && count < 50) {
              val rowId = if (idIdx >= 0) cursor.getString(idIdx) else ""
              val number =
                (if (numIdx >= 0) cursor.getString(numIdx) else null).orEmpty().ifBlank { "Private" }
              val contactName = (if (nameIdx >= 0) cursor.getString(nameIdx) else null).orEmpty()
              val rawType = if (typeIdx >= 0) cursor.getInt(typeIdx) else CallLog.Calls.INCOMING_TYPE
              val duration = if (durIdx >= 0) cursor.getInt(durIdx) else 0
              val dateMillis =
                if (dateIdx >= 0) cursor.getLong(dateIdx) else System.currentTimeMillis()

              val callType =
                when (rawType) {
                  CallLog.Calls.OUTGOING_TYPE -> "OUTGOING"
                  CallLog.Calls.MISSED_TYPE -> "MISSED"
                  CallLog.Calls.REJECTED_TYPE -> "REJECTED"
                  else -> "INCOMING"
                }

              val stableId =
                if (rowId.isNotBlank()) "call_${rowId}_$dateMillis" else null
              repository.saveCallLogOfflineFirst(
                childId = childId,
                phoneNumber = number,
                contactName = contactName,
                callType = callType,
                durationSeconds = duration,
                isNetworkAvailable = isOnline,
                capturedAtMillis = dateMillis,
                customId = stableId,
              )
              if (dateMillis > newestMillis) newestMillis = dateMillis
              count++
            }
          }
        if (newestMillis > lastSync) {
          prefs.setLastCallLogSyncMillis(newestMillis)
        }
      } catch (_: SecurityException) {
        return@withContext 0
      }
      count
    }

  @Suppress("DEPRECATION")
  suspend fun reverseGeocode(context: Context, lat: Double, lng: Double): String =
    withContext(Dispatchers.IO) {
      try {
        val geocoder = Geocoder(context, Locale.getDefault())
        val results = geocoder.getFromLocation(lat, lng, 1)
        val addr = results?.firstOrNull()
        if (addr != null) {
          listOfNotNull(addr.subLocality, addr.locality, addr.adminArea)
            .filter { it.isNotBlank() }
            .joinToString(", ")
            .ifBlank { "%.4f, %.4f".format(lat, lng) }
        } else {
          "%.4f, %.4f".format(lat, lng)
        }
      } catch (_: Exception) {
        "%.4f, %.4f".format(lat, lng)
      }
    }
}
