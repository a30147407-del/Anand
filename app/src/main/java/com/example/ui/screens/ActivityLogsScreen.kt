package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallMade
import androidx.compose.material.icons.automirrored.rounded.CallMissed
import androidx.compose.material.icons.automirrored.rounded.CallReceived
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.local.OfflineCallLogEntity
import com.example.data.local.OfflineNotificationEntity
import com.example.data.local.OfflineSyncSummary
import com.example.data.model.BlockedContentEvent
import com.example.data.model.ChildCallLog
import com.example.data.model.ChildDevice
import com.example.data.model.ChildNotificationLog
import com.example.service.DeviceTelemetryHelper
import com.example.viewmodel.KidGuardViewModel

@Composable
fun ActivityLogsScreen(
  viewModel: KidGuardViewModel,
  activeChild: ChildDevice?,
  notifications: List<ChildNotificationLog>,
  callLogs: List<ChildCallLog>,
  blockedEvents: List<BlockedContentEvent>,
  localPendingNotifs: List<OfflineNotificationEntity>,
  localPendingCalls: List<OfflineCallLogEntity>,
  syncSummary: OfflineSyncSummary,
  isOnline: Boolean,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var selectedTab by remember { mutableIntStateOf(0) } // 0=Notifs, 1=Calls, 2=Blocked
  var hasNotifAccess by remember {
    mutableStateOf(DeviceTelemetryHelper.hasNotificationListenerPermission(context))
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        hasNotifAccess = DeviceTelemetryHelper.hasNotificationListenerPermission(context)
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val callLogPermLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) viewModel.syncCallLogsNow(context)
      else viewModel.showMessage("Call Log permission denied.")
    }

  if (activeChild == null) {
    BoxEmptyNotice("Select or add a child profile to view synced notifications, call logs, and alerts.")
    return
  }

  val pendingLocalNotifs = remember(localPendingNotifs) { localPendingNotifs.filter { !it.synced } }
  val pendingLocalCalls = remember(localPendingCalls) { localPendingCalls.filter { !it.synced } }

  Column(modifier = modifier.fillMaxSize()) {
    SingleChoiceSegmentedButtonRow(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
      SegmentedButton(
        selected = selectedTab == 0,
        onClick = { selectedTab = 0 },
        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
        icon = { Icon(Icons.Rounded.Notifications, contentDescription = null) },
      ) {
        Text("Alerts (${notifications.size + pendingLocalNotifs.size})")
      }
      SegmentedButton(
        selected = selectedTab == 1,
        onClick = { selectedTab = 1 },
        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
        icon = { Icon(Icons.Rounded.Phone, contentDescription = null) },
      ) {
        Text("Calls (${callLogs.size + pendingLocalCalls.size})")
      }
      SegmentedButton(
        selected = selectedTab == 2,
        onClick = { selectedTab = 2 },
        shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
        icon = { Icon(Icons.Rounded.Block, contentDescription = null) },
      ) {
        Text("Blocked (${blockedEvents.size})")
      }
    }

    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      // Offline Sync Queue Banner
      if (syncSummary.totalPending > 0 || !isOnline) {
        item {
          Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.tertiaryContainer,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(14.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
              ) {
                Icon(Icons.Rounded.CloudOff, contentDescription = null)
                Column {
                  Text(
                    text =
                      if (!isOnline) "Offline — Saving Locally"
                      else "${syncSummary.totalPending} Offline Records Waiting",
                    style = MaterialTheme.typography.labelLarge,
                  )
                  Text(
                    text =
                      "Notifications (${syncSummary.pendingNotifications}) & Call Logs (${syncSummary.pendingCallLogs}) auto-sync when internet connects.",
                    style = MaterialTheme.typography.bodySmall,
                  )
                }
              }
              if (isOnline) {
                Button(onClick = { viewModel.flushOfflineQueueNow() }) {
                  Text("Sync")
                }
              }
            }
          }
        }
      }

      when (selectedTab) {
        0 -> {
          // Notification Listener Permission Check
          if (!hasNotifAccess) {
            item {
              Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  modifier = Modifier.padding(14.dp),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text("Notification Listener Access", style = MaterialTheme.typography.labelLarge)
                    Text(
                      "Enable KidGuard in Notification Access to forward child app notifications.",
                      style = MaterialTheme.typography.bodySmall,
                    )
                  }
                  TextButton(
                    onClick = {
                      context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                  ) {
                    Text("Enable")
                  }
                }
              }
            }
          }

          // Locally queued (offline) notifications first
          items(pendingLocalNotifs, key = { "local_${it.id}" }) { ntf ->
            NotificationLogCard(
              appName = ntf.appName,
              title = ntf.title,
              content = ntf.content,
              flagged = ntf.flaggedContent,
              timestamp = ntf.capturedAtMillis,
              badgeText = "Saved Offline (Pending Sync)",
              isPendingOffline = true,
            )
          }

          if (notifications.isEmpty() && pendingLocalNotifs.isEmpty()) {
            item {
              Text(
                text = "No notifications captured yet. Enable Notification Access on the child device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          } else {
            items(notifications, key = { it.id }) { ntf ->
              NotificationLogCard(
                appName = ntf.appName,
                title = ntf.title,
                content = ntf.content,
                flagged = ntf.flaggedContent,
                timestamp = ntf.capturedAtMillis,
                badgeText = if (ntf.syncedFromOffline) "Synced from Offline" else null,
                isPendingOffline = false,
              )
            }
          }
        }

        1 -> {
          item {
            val hasCallPerm =
              DeviceTelemetryHelper.hasPermission(context, Manifest.permission.READ_CALL_LOG)
            OutlinedButton(
              onClick = {
                if (hasCallPerm) {
                  viewModel.syncCallLogsNow(context)
                } else {
                  callLogPermLauncher.launch(Manifest.permission.READ_CALL_LOG)
                }
              },
              modifier = Modifier.fillMaxWidth().testTag("sync_call_logs_button"),
            ) {
              Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text(if (hasCallPerm) "Sync Device Call Logs Now" else "Grant Call Log Permission & Sync")
            }
          }

          items(pendingLocalCalls, key = { "local_call_${it.id}" }) { call ->
            CallLogCard(
              contactName = call.contactName,
              phoneNumber = call.phoneNumber,
              callType = call.callType,
              durationSeconds = call.durationSeconds,
              timestamp = call.capturedAtMillis,
              badgeText = "Saved Offline (Pending Sync)",
              isPendingOffline = true,
            )
          }

          if (callLogs.isEmpty() && pendingLocalCalls.isEmpty()) {
            item {
              Text(
                text = "No call logs synced yet. Tap 'Sync Device Call Logs Now' on the child phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          } else {
            items(callLogs, key = { it.id }) { call ->
              CallLogCard(
                contactName = call.contactName,
                phoneNumber = call.phoneNumber,
                callType = call.callType,
                durationSeconds = call.durationSeconds,
                timestamp = call.capturedAtMillis,
                badgeText = if (call.syncedFromOffline) "Synced from Offline" else null,
                isPendingOffline = false,
              )
            }
          }
        }

        2 -> {
          if (blockedEvents.isEmpty()) {
            item {
              Text(
                text = "No inappropriate websites, keywords, or restricted apps have been blocked yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          } else {
            items(blockedEvents, key = { it.id }) { evt ->
              Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  modifier = Modifier.padding(14.dp).fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(12.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(
                    Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                  )
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = "${evt.eventType}: ${evt.target}",
                      style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                      text = evt.reason,
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                  Text(
                    text = formatShortTime(evt.capturedAtMillis),
                    style = MaterialTheme.typography.labelSmall,
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun NotificationLogCard(
  appName: String,
  title: String,
  content: String,
  flagged: Boolean,
  timestamp: Long,
  badgeText: String?,
  isPendingOffline: Boolean,
) {
  Card(
    colors =
      CardDefaults.cardColors(
        containerColor =
          if (flagged) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
          else MaterialTheme.colorScheme.surface
      ),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = appName,
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
        )
        Text(
          text = formatShortTime(timestamp),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (title.isNotBlank()) {
        Text(text = title, style = MaterialTheme.typography.titleMedium)
      }
      if (content.isNotBlank()) {
        Text(
          text = content,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (flagged) {
          Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.error,
          ) {
            Text(
              text = "Flagged Content",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onError,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
          }
        }
        if (badgeText != null) {
          Surface(
            shape = RoundedCornerShape(8.dp),
            color =
              if (isPendingOffline) MaterialTheme.colorScheme.tertiaryContainer
              else MaterialTheme.colorScheme.secondaryContainer,
          ) {
            Text(
              text = badgeText,
              style = MaterialTheme.typography.labelSmall,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun CallLogCard(
  contactName: String,
  phoneNumber: String,
  callType: String,
  durationSeconds: Int,
  timestamp: Long,
  badgeText: String?,
  isPendingOffline: Boolean,
) {
  val icon =
    when (callType) {
      "OUTGOING" -> Icons.AutoMirrored.Rounded.CallMade
      "MISSED", "REJECTED" -> Icons.AutoMirrored.Rounded.CallMissed
      else -> Icons.AutoMirrored.Rounded.CallReceived
    }
  val iconTint =
    when (callType) {
      "MISSED", "REJECTED" -> MaterialTheme.colorScheme.error
      "OUTGOING" -> MaterialTheme.colorScheme.secondary
      else -> MaterialTheme.colorScheme.primary
    }

  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.padding(14.dp).fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(icon, contentDescription = callType, tint = iconTint)
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = contactName.ifBlank { phoneNumber },
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Medium,
        )
        Text(
          text = "$phoneNumber • $callType • ${durationSeconds}s",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (badgeText != null) {
          Surface(
            shape = RoundedCornerShape(8.dp),
            color =
              if (isPendingOffline) MaterialTheme.colorScheme.tertiaryContainer
              else MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.padding(top = 4.dp),
          ) {
            Text(
              text = badgeText,
              style = MaterialTheme.typography.labelSmall,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
          }
        }
      }
      Text(
        text = formatShortTime(timestamp),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
