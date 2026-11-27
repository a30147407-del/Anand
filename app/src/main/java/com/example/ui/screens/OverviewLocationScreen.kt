package com.example.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.OfflineSyncSummary
import com.example.data.model.ChildDevice
import com.example.data.model.LocationPoint
import com.example.service.DeviceTelemetryHelper
import com.example.viewmodel.KidGuardViewModel
import com.example.viewmodel.UiState
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@SuppressLint("MissingPermission")
@Composable
fun OverviewLocationScreen(
  viewModel: KidGuardViewModel,
  childrenState: UiState<List<ChildDevice>>,
  activeChild: ChildDevice?,
  locations: List<LocationPoint>,
  notifCount: Int,
  callCount: Int,
  blockedCount: Int,
  syncSummary: OfflineSyncSummary,
  isOnline: Boolean,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var showAddChildDialog by remember { mutableStateOf(false) }
  var isLocating by remember { mutableStateOf(false) }

  suspend fun fetchBestLocationAndRecord() {
    isLocating = true
    try {
      val loc = resolveBestDeviceLocation(context)
      if (loc != null) {
        viewModel.recordLocationNow(
          context = context,
          latitude = loc.latitude,
          longitude = loc.longitude,
          accuracyMeters = loc.accuracy.toDouble(),
        )
      } else {
        viewModel.showMessage(
          "GPS fix unavailable. Turn on device Location/GPS and try again."
        )
      }
    } finally {
      isLocating = false
    }
  }

  val locationPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { perms ->
      val granted =
        perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
          perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
      if (granted) {
        scope.launch { fetchBestLocationAndRecord() }
      } else {
        viewModel.showMessage("Location permission is needed to capture live GPS.")
      }
    }

  val children = (childrenState as? UiState.Success)?.data.orEmpty()

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    // Child selector row
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Monitored Children",
          style = MaterialTheme.typography.titleLarge,
        )
        TextButton(
          onClick = { showAddChildDialog = true },
          modifier = Modifier.testTag("add_child_button"),
        ) {
          Icon(Icons.Rounded.Add, contentDescription = "Add child")
          Spacer(Modifier.width(4.dp))
          Text("Add Child")
        }
      }

      when (childrenState) {
        is UiState.Loading -> {
          Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator()
          }
        }
        is UiState.Error -> {
          Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Text(
                text = "Could not load child profiles",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
              )
              Text(
                text = childrenState.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
              )
            }
          }
        }
        is UiState.Success -> {
          if (children.isEmpty()) {
            Card(
              colors =
                CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Text(
                  text = "Welcome to KidGuard",
                  style = MaterialTheme.typography.titleLarge,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                  text =
                    "Add your child's profile to start tracking live GPS location, app usage limits, content blocking, notifications, and call logs.",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Button(
                  onClick = { showAddChildDialog = true },
                  modifier = Modifier.testTag("empty_add_child_button"),
                ) {
                  Icon(Icons.Rounded.Add, contentDescription = null)
                  Spacer(Modifier.width(8.dp))
                  Text("Create Child Profile")
                }
              }
            }
          } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              items(children, key = { it.id }) { child ->
                FilterChip(
                  selected = child.id == activeChild?.id,
                  onClick = { viewModel.selectChild(child.id) },
                  label = { Text("${child.name} (${child.pairingCode})") },
                  leadingIcon = {
                    Icon(
                      imageVector = Icons.Rounded.Shield,
                      contentDescription = null,
                      modifier = Modifier.size(18.dp),
                    )
                  },
                )
              }
            }
          }
        }
      }
    }

    if (activeChild != null) {
      // Quick Stats Grid
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          StatPillCard(
            icon = Icons.Rounded.Notifications,
            label = "Alerts",
            value = notifCount.toString(),
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.weight(1f),
          )
          StatPillCard(
            icon = Icons.Rounded.Call,
            label = "Calls",
            value = callCount.toString(),
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.weight(1f),
          )
          StatPillCard(
            icon = Icons.Rounded.Block,
            label = "Blocked",
            value = blockedCount.toString(),
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.weight(1f),
          )
        }
      }

      // Offline Queue Banner if pending
      item {
        Surface(
          shape = MaterialTheme.shapes.medium,
          color =
            if (!isOnline || syncSummary.totalPending > 0)
              MaterialTheme.colorScheme.tertiaryContainer
            else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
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
              Icon(
                imageVector =
                  if (isOnline) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                contentDescription = null,
              )
              Column {
                Text(
                  text =
                    if (!isOnline) "Offline Vault Active"
                    else if (syncSummary.totalPending > 0) "Internet Restored — Syncing"
                    else "Real-Time Sync Connected",
                  style = MaterialTheme.typography.labelLarge,
                )
                Text(
                  text =
                    if (syncSummary.totalPending > 0)
                      "${syncSummary.totalPending} local record(s) queued in app"
                    else "All location, notification & call logs up to date",
                  style = MaterialTheme.typography.bodySmall,
                )
              }
            }
            if (syncSummary.totalPending > 0 && isOnline) {
              TextButton(onClick = { viewModel.flushOfflineQueueNow() }) {
                Text("Sync")
              }
            }
          }
        }
      }

      // Real-Time Location & Safe Zone Radar Card
      item {
        val lat = activeChild.lastLatitude
        val lng = activeChild.lastLongitude
        val distanceFromSafeZone =
          if (
            lat != null &&
              lng != null &&
              activeChild.safeZoneLat != null &&
              activeChild.safeZoneLng != null
          ) {
            haversineMeters(lat, lng, activeChild.safeZoneLat, activeChild.safeZoneLng)
          } else {
            null
          }
        val insideSafeZone =
          distanceFromSafeZone == null || distanceFromSafeZone <= activeChild.safeZoneRadiusMeters

        Card(
          shape = MaterialTheme.shapes.large,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  Icons.Rounded.LocationOn,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                )
                Column {
                  Text(
                    text = "${activeChild.name}'s Live Location",
                    style = MaterialTheme.typography.titleMedium,
                  )
                  Text(
                    text = activeChild.deviceModel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
              Surface(
                shape = CircleShape,
                color =
                  if (insideSafeZone) MaterialTheme.colorScheme.primaryContainer
                  else MaterialTheme.colorScheme.errorContainer,
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  Icon(
                    Icons.Rounded.BatteryChargingFull,
                    contentDescription = "Battery",
                    modifier = Modifier.size(14.dp),
                  )
                  Text(
                    text = "${activeChild.batteryLevel}%",
                    style = MaterialTheme.typography.labelSmall,
                  )
                }
              }
            }

            // Custom Canvas Safety Radar
            SafetyRadarCanvas(
              insideSafeZone = insideSafeZone,
              hasLocation = lat != null && lng != null,
              address = activeChild.lastAddress ?: "Waiting for GPS fix...",
              coordinatesText =
                if (lat != null && lng != null) "%.5f, %.5f".format(lat, lng)
                else "Tap Locate Now to capture device GPS",
            )

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Button(
                onClick = {
                  if (isLocating) return@Button
                  val hasPerm =
                    DeviceTelemetryHelper.hasPermission(
                      context,
                      Manifest.permission.ACCESS_FINE_LOCATION,
                    ) ||
                      DeviceTelemetryHelper.hasPermission(
                        context,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                      )
                  if (hasPerm) {
                    scope.launch { fetchBestLocationAndRecord() }
                  } else {
                    locationPermissionLauncher.launch(
                      arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                      )
                    )
                  }
                },
                enabled = !isLocating,
                modifier = Modifier.weight(1f).testTag("locate_now_button"),
              ) {
                if (isLocating) {
                  CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp,
                  )
                } else {
                  Icon(Icons.Rounded.GpsFixed, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text(if (isLocating) "Locating..." else "Locate Now")
              }

              OutlinedButton(
                onClick = {
                  if (lat != null && lng != null) {
                    val geoUri = Uri.parse("geo:$lat,$lng?q=$lat,$lng(${Uri.encode(activeChild.name)})")
                    try {
                      context.startActivity(Intent(Intent.ACTION_VIEW, geoUri))
                    } catch (_: ActivityNotFoundException) {
                      try {
                        val webUri = Uri.parse("https://maps.google.com/?q=$lat,$lng")
                        context.startActivity(Intent(Intent.ACTION_VIEW, webUri))
                      } catch (_: Exception) {
                        viewModel.showMessage("No map or browser app installed to open coordinates.")
                      }
                    }
                  }
                },
                enabled = lat != null && lng != null,
                modifier = Modifier.weight(1f),
              ) {
                Icon(Icons.Rounded.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open Maps")
              }
            }

            // Safe Zone Radius Setting
            var radiusSlider by remember(activeChild.id, activeChild.safeZoneRadiusMeters) {
              mutableFloatStateOf(activeChild.safeZoneRadiusMeters.toFloat())
            }
            Column {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = "Safe Zone Radius: ${radiusSlider.toInt()} m",
                  style = MaterialTheme.typography.labelLarge,
                )
                if (lat != null && lng != null) {
                  TextButton(
                    onClick = {
                      viewModel.updateContentFilter(
                        safeZoneLat = lat,
                        safeZoneLng = lng,
                        safeZoneRadiusMeters = radiusSlider.toInt(),
                      )
                    }
                  ) {
                    Text("Pin Safe Zone Here")
                  }
                }
              }
              Slider(
                value = radiusSlider,
                onValueChange = { radiusSlider = it },
                valueRange = 100f..5000f,
                onValueChangeFinished = {
                  viewModel.updateContentFilter(safeZoneRadiusMeters = radiusSlider.toInt())
                },
              )
              if (distanceFromSafeZone != null) {
                Text(
                  text =
                    if (insideSafeZone)
                      "Inside safe zone (${distanceFromSafeZone.toInt()} m from center)"
                    else
                      "Outside safe zone! (${distanceFromSafeZone.toInt()} m away)",
                  style = MaterialTheme.typography.bodySmall,
                  color =
                    if (insideSafeZone) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error,
                )
              }
            }
          }
        }
      }

      // Location History
      item {
        Text(
          text = "Recent Location Trail",
          style = MaterialTheme.typography.titleMedium,
        )
      }

      if (locations.isEmpty()) {
        item {
          Text(
            text = "No GPS breadcrumbs recorded yet. Tap 'Locate Now' or enable Child Companion Mode.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        items(locations.take(10), key = { it.id }) { point ->
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(14.dp).fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = point.address.ifBlank { "%.4f, %.4f".format(point.latitude, point.longitude) },
                  style = MaterialTheme.typography.bodyLarge,
                  fontWeight = FontWeight.Medium,
                )
                Text(
                  text =
                    "%.5f, %.5f • ±${point.accuracyMeters.toInt()}m".format(
                      point.latitude,
                      point.longitude,
                    ),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Text(
                text = formatShortTime(point.capturedAtMillis),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }

  if (showAddChildDialog) {
    var nameInput by remember { mutableStateOf("") }
    var limitInput by remember { mutableStateOf("120") }
    AlertDialog(
      onDismissRequest = { showAddChildDialog = false },
      title = { Text("Add Child Profile") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          OutlinedTextField(
            value = nameInput,
            onValueChange = { nameInput = it },
            label = { Text("Child Name") },
            placeholder = { Text("e.g., Aarav") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("child_name_input"),
          )
          OutlinedTextField(
            value = limitInput,
            onValueChange = { if (it.all { ch -> ch.isDigit() }) limitInput = it },
            label = { Text("Daily Screen Limit (minutes)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            if (nameInput.isNotBlank()) {
              viewModel.createChildProfile(
                name = nameInput,
                dailyLimitMinutes = limitInput.toIntOrNull() ?: 120,
              )
              showAddChildDialog = false
            }
          },
          modifier = Modifier.testTag("confirm_add_child_button"),
        ) {
          Text("Create")
        }
      },
      dismissButton = {
        TextButton(onClick = { showAddChildDialog = false }) { Text("Cancel") }
      },
    )
  }
}

@Composable
private fun StatPillCard(
  icon: ImageVector,
  label: String,
  value: String,
  containerColor: Color,
  contentColor: Color,
  modifier: Modifier = Modifier,
) {
  Surface(shape = MaterialTheme.shapes.medium, color = containerColor, modifier = modifier) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Icon(icon, contentDescription = label, tint = contentColor, modifier = Modifier.size(18.dp))
      Text(
        text = value,
        style = MaterialTheme.typography.headlineSmall,
        color = contentColor,
      )
      Text(text = label, style = MaterialTheme.typography.labelLarge, color = contentColor)
    }
  }
}

@Composable
private fun SafetyRadarCanvas(
  insideSafeZone: Boolean,
  hasLocation: Boolean,
  address: String,
  coordinatesText: String,
) {
  val transition = rememberInfiniteTransition(label = "radar")
  val pulse by
    transition.animateFloat(
      initialValue = 0.2f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(tween(2000), RepeatMode.Restart),
      label = "pulse",
    )

  val radarColor =
    if (insideSafeZone) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error

  Box(
    modifier =
      Modifier.fillMaxWidth()
        .height(148.dp)
        .background(
          color = radarColor.copy(alpha = 0.08f),
          shape = RoundedCornerShape(16.dp),
        )
        .padding(14.dp)
  ) {
    Canvas(modifier = Modifier.size(110.dp).align(Alignment.CenterEnd)) {
      val center = Offset(size.width / 2f, size.height / 2f)
      val maxRadius = size.minDimension / 2f
      drawCircle(
        color = radarColor.copy(alpha = 0.25f),
        radius = maxRadius * 0.9f,
        center = center,
        style = Stroke(width = 2.dp.toPx()),
      )
      drawCircle(
        color = radarColor.copy(alpha = 0.20f),
        radius = maxRadius * 0.55f,
        center = center,
        style = Stroke(width = 1.5.dp.toPx()),
      )
      if (hasLocation) {
        drawCircle(
          color = radarColor.copy(alpha = (1f - pulse) * 0.45f),
          radius = maxRadius * pulse,
          center = center,
        )
      }
      drawCircle(
        color = radarColor,
        radius = 8.dp.toPx(),
        center = center,
      )
    }

    Column(
      modifier = Modifier.align(Alignment.CenterStart).fillMaxWidth(0.68f),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Surface(
        shape = RoundedCornerShape(8.dp),
        color = radarColor.copy(alpha = 0.16f),
      ) {
        Text(
          text =
            if (!hasLocation) "GPS STANDBY"
            else if (insideSafeZone) "SAFE ZONE OK"
            else "SAFE ZONE ALERT",
          style = MaterialTheme.typography.labelSmall,
          color = radarColor,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
      }
      Text(
        text = address,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 2,
      )
      Text(
        text = coordinatesText,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
  val r = 6371000.0
  val dLat = Math.toRadians(lat2 - lat1)
  val dLon = Math.toRadians(lon2 - lon1)
  val a =
    sin(dLat / 2) * sin(dLat / 2) +
      cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
  val c = 2 * atan2(sqrt(a), sqrt(1 - a))
  return r * c
}

fun formatShortTime(millis: Long): String {
  if (millis <= 0L) return ""
  return SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(millis))
}

@SuppressLint("MissingPermission")
suspend fun resolveBestDeviceLocation(context: Context): Location? {
  val fused = LocationServices.getFusedLocationProviderClient(context)
  try {
    val fresh =
      fused
        .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token)
        .await()
    if (fresh != null) return fresh
  } catch (_: Exception) {}

  try {
    val last = fused.lastLocation.await()
    if (last != null) return last
  } catch (_: Exception) {}

  val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
  return listOf(
    LocationManager.GPS_PROVIDER,
    LocationManager.NETWORK_PROVIDER,
    LocationManager.PASSIVE_PROVIDER,
  )
    .firstNotNullOfOrNull { provider ->
      try {
        lm.getLastKnownLocation(provider)
      } catch (_: Exception) {
        null
      }
    }
}
