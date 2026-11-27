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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.local.DeviceRole
import com.example.data.local.OfflineSyncSummary
import com.example.data.model.ChildDevice
import com.example.service.DeviceTelemetryHelper
import com.example.viewmodel.KidGuardViewModel
import kotlinx.coroutines.launch

@Composable
fun ChildCompanionScreen(
  viewModel: KidGuardViewModel,
  activeChild: ChildDevice?,
  syncSummary: OfflineSyncSummary,
  isOnline: Boolean,
  parentPin: String,
  onOpenCheckInTab: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val scope = rememberCoroutineScope()
  var showPinDialog by remember { mutableStateOf(false) }

  fun readPermSnapshot(): List<Boolean> =
    listOf(
      DeviceTelemetryHelper.hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
        DeviceTelemetryHelper.hasPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION),
      DeviceTelemetryHelper.hasPermission(context, Manifest.permission.READ_CALL_LOG),
      DeviceTelemetryHelper.hasNotificationListenerPermission(context),
      DeviceTelemetryHelper.hasUsageStatsPermission(context),
    )

  var permSnapshot by remember { mutableStateOf(readPermSnapshot()) }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        permSnapshot = readPermSnapshot()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val permLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
      permSnapshot = readPermSnapshot()
      viewModel.syncCallLogsNow(context)
    }

  val hasLocation = permSnapshot[0]
  val hasCallLog = permSnapshot[1]
  val hasNotifAccess = permSnapshot[2]
  val hasUsageAccess = permSnapshot[3]

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    // Persistent Transparent Protection Banner
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(18.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(Icons.Rounded.Shield, contentDescription = null, modifier = Modifier.size(28.dp))
            Column {
              Text("KidGuard Child Protection Active", style = MaterialTheme.typography.titleLarge)
              Text(
                text = "Monitored profile: ${activeChild?.name ?: "Unassigned"}",
                style = MaterialTheme.typography.bodyMedium,
              )
            }
          }
          Text(
            text =
              "Location, app limits, content blocking, notifications, and call logs are shared transparently with your parent's dashboard.",
            style = MaterialTheme.typography.bodySmall,
          )
        }
      }
    }

    if (activeChild == null) {
      item {
        Surface(
          shape = MaterialTheme.shapes.medium,
          color = MaterialTheme.colorScheme.errorContainer,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = "No Child Profile Selected",
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
              text =
                "Unlock Parent Dashboard (PIN 1234) and create a child profile first so telemetry can sync.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onErrorContainer,
            )
          }
        }
      }
    }

    // Offline Vault Card
    item {
      Surface(
        shape = MaterialTheme.shapes.medium,
        color =
          if (!isOnline || syncSummary.totalPending > 0)
            MaterialTheme.colorScheme.tertiaryContainer
          else MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = if (isOnline) Icons.Rounded.Sync else Icons.Rounded.CloudOff,
              contentDescription = null,
            )
            Text(
              text =
                if (!isOnline) "No Internet — Offline Vault Saving All Logs"
                else "Online — Auto-Sync Active",
              style = MaterialTheme.typography.titleMedium,
            )
          }
          Text(
            text =
              "Queued locally in app: ${syncSummary.pendingNotifications} notifications, ${syncSummary.pendingCallLogs} call logs, ${syncSummary.pendingLocations} locations.",
            style = MaterialTheme.typography.bodySmall,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (activeChild != null) {
              OutlinedButton(
                onClick = {
                  scope.launch {
                    if (hasLocation) {
                      val loc = resolveBestDeviceLocation(context)
                      if (loc != null) {
                        viewModel.recordLocationNow(
                          context = context,
                          latitude = loc.latitude,
                          longitude = loc.longitude,
                          accuracyMeters = loc.accuracy.toDouble(),
                        )
                      }
                    }
                    if (hasCallLog) {
                      viewModel.syncCallLogsNow(context)
                    }
                    if (isOnline) {
                      viewModel.flushOfflineQueueNow()
                    }
                  }
                }
              ) {
                Text("Sync Now")
              }
            }
            if (syncSummary.totalPending > 0 && isOnline) {
              Button(onClick = { viewModel.flushOfflineQueueNow() }) {
                Text("Upload Queue (${syncSummary.totalPending})")
              }
            }
          }
        }
      }
    }

    // Pending Parent Check-In Request or Manual Check-In Access
    if (activeChild != null) {
      item {
        Card(
          colors =
            CardDefaults.cardColors(
              containerColor =
                if (activeChild.activeCheckInRequest != "none")
                  MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surface
            ),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector =
                  if (activeChild.activeCheckInRequest != "none")
                    Icons.Rounded.NotificationsActive
                  else Icons.Rounded.CameraAlt,
                contentDescription = null,
              )
              Text(
                text =
                  if (activeChild.activeCheckInRequest != "none")
                    "Parent Requested ${activeChild.activeCheckInRequest.uppercase()} Check-In"
                  else "Camera, Mic & Screen Check-In",
                style = MaterialTheme.typography.titleMedium,
              )
            }
            Button(onClick = onOpenCheckInTab) {
              Text(
                if (activeChild.activeCheckInRequest != "none") "Respond to Check-In"
                else "Open Check-In Controls"
              )
            }
          }
        }
      }
    }

    // Permission Readiness Checklist
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text("Child Device Setup Checklist", style = MaterialTheme.typography.titleMedium)

          PermissionStatusRow("GPS Location Access", hasLocation) {
            permLauncher.launch(
              arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
              )
            )
          }
          PermissionStatusRow("Call Logs Sync Permission", hasCallLog) {
            permLauncher.launch(arrayOf(Manifest.permission.READ_CALL_LOG))
          }
          PermissionStatusRow("Notification Listener Access", hasNotifAccess) {
            try {
              context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: Exception) {
              viewModel.showMessage("Open Settings > Apps > Special App Access > Notification Access.")
            }
          }
          PermissionStatusRow("App Usage Stats Access", hasUsageAccess) {
            try {
              context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } catch (_: Exception) {
              viewModel.showMessage("Open Settings > Apps > Special App Access > Usage Access.")
            }
          }
        }
      }
    }

    // PIN-Protected Return to Parent Dashboard
    item {
      OutlinedButton(
        onClick = { showPinDialog = true },
        modifier = Modifier.fillMaxWidth().testTag("switch_to_parent_button"),
      ) {
        Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Parent Unlock (Switch to Parent Dashboard)")
      }
    }
  }

  if (showPinDialog) {
    var enteredPin by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf(false) }
    AlertDialog(
      onDismissRequest = { showPinDialog = false },
      title = { Text("Enter Parent PIN") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            "Default Parent PIN is 1234.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedTextField(
            value = enteredPin,
            onValueChange = {
              if (it.length <= 4 && it.all { ch -> ch.isDigit() }) {
                enteredPin = it
                pinError = false
              }
            },
            label = { Text("4-digit PIN") },
            singleLine = true,
            isError = pinError,
          )
          if (pinError) {
            Text(
              "Incorrect PIN. Try again.",
              color = MaterialTheme.colorScheme.error,
              style = MaterialTheme.typography.bodySmall,
            )
          }
        }
      },
      confirmButton = {
        Button(
          onClick = {
            if (enteredPin == parentPin) {
              showPinDialog = false
              viewModel.switchRole(DeviceRole.PARENT, context)
            } else {
              pinError = true
            }
          }
        ) {
          Text("Unlock")
        }
      },
      dismissButton = {
        TextButton(onClick = { showPinDialog = false }) { Text("Cancel") }
      },
    )
  }
}

@Composable
private fun PermissionStatusRow(
  label: String,
  granted: Boolean,
  onEnable: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier.weight(1f),
    ) {
      Icon(
        imageVector =
          if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
        contentDescription = null,
        tint =
          if (granted) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
      )
      Text(label, style = MaterialTheme.typography.bodyMedium)
    }
    if (!granted) {
      TextButton(onClick = onEnable) { Text("Enable") }
    } else {
      Text(
        "Ready",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
      )
    }
  }
}
