package com.example.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AppRestrictionRule
import com.example.data.model.BlockedDomainRule
import com.example.data.model.ChildDevice
import com.example.data.repository.ContentCheckResult
import com.example.service.DeviceTelemetryHelper
import com.example.service.InstalledAppUsage
import com.example.service.SafeDnsVpnService
import com.example.viewmodel.KidGuardViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppsAndFilterScreen(
  viewModel: KidGuardViewModel,
  activeChild: ChildDevice?,
  appRules: List<AppRestrictionRule>,
  installedApps: List<InstalledAppUsage>,
  blockedDomains: List<BlockedDomainRule>,
  lastUrlCheck: ContentCheckResult?,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var selectedTab by remember { mutableIntStateOf(0) } // 0 = App Limits, 1 = Content Filter
  var hasUsageAccess by remember {
    mutableStateOf(DeviceTelemetryHelper.hasUsageStatsPermission(context))
  }
  val safeDnsRunning by SafeDnsVpnService.isActive.collectAsStateWithLifecycle()

  val vpnLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
      if (result.resultCode == Activity.RESULT_OK) {
        context.startService(Intent(context, SafeDnsVpnService::class.java))
      } else {
        viewModel.showMessage("VPN permission is required for SafeDNS Content Shield.")
      }
    }

  LaunchedEffect(activeChild?.id) { viewModel.refreshInstalledApps(context) }

  androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        hasUsageAccess = DeviceTelemetryHelper.hasUsageStatsPermission(context)
        viewModel.refreshInstalledApps(context)
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  if (activeChild == null) {
    BoxEmptyNotice("Select or add a child profile in Overview to configure app limits and content filters.")
    return
  }

  Column(modifier = modifier.fillMaxSize()) {
    SingleChoiceSegmentedButtonRow(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
      SegmentedButton(
        selected = selectedTab == 0,
        onClick = { selectedTab = 0 },
        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
        icon = { Icon(Icons.Rounded.Apps, contentDescription = null) },
      ) {
        Text("App Usage Limits")
      }
      SegmentedButton(
        selected = selectedTab == 1,
        onClick = { selectedTab = 1 },
        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
        icon = { Icon(Icons.Rounded.Security, contentDescription = null) },
      ) {
        Text("Content Blocker")
      }
    }

    if (selectedTab == 0) {
      val rulesByPkg = remember(appRules) { appRules.associateBy { it.packageName } }

      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        item {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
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
                  Icon(Icons.Rounded.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                  Text("Daily Screen Time Budget", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                  text = "${activeChild.dailyScreenLimitMinutes} min/day",
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
              var limit by remember(activeChild.id, activeChild.dailyScreenLimitMinutes) {
                mutableStateOf(activeChild.dailyScreenLimitMinutes.toFloat())
              }
              Slider(
                value = limit,
                onValueChange = { limit = it },
                valueRange = 15f..360f,
                onValueChangeFinished = {
                  viewModel.updateContentFilter(dailyScreenLimitMinutes = limit.toInt())
                },
              )
            }
          }
        }

        if (!hasUsageAccess) {
          item {
            Surface(
              shape = MaterialTheme.shapes.medium,
              color = MaterialTheme.colorScheme.tertiaryContainer,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier.padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text("Usage Access Required", style = MaterialTheme.typography.labelLarge)
                  Text(
                    "Grant Usage Stats permission to read real per-app screen time on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                  )
                }
                TextButton(
                  onClick = {
                    context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                  }
                ) {
                  Text("Grant")
                }
              }
            }
          }
        }

        item {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text("Installed Apps (${installedApps.size})", style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { viewModel.refreshInstalledApps(context) }) {
              Icon(Icons.Rounded.Refresh, contentDescription = "Refresh installed apps")
            }
          }
        }

        items(installedApps, key = { it.packageName }) { app ->
          val rule = rulesByPkg[app.packageName]
          val isBlocked = rule?.isBlocked ?: false
          val limitMins = rule?.dailyLimitMinutes ?: 60
          val usedMins = maxOf(app.usedMinutesToday, rule?.usedMinutesToday ?: 0)
          val progress = if (limitMins > 0) (usedMins.toFloat() / limitMins).coerceIn(0f, 1f) else 0f

          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(app.appName, style = MaterialTheme.typography.titleMedium)
                  Text(
                    text =
                      if (isBlocked) "Blocked by Parent"
                      else "Used ${usedMins}m / ${limitMins}m limit",
                    style = MaterialTheme.typography.bodySmall,
                    color =
                      if (isBlocked || (limitMins > 0 && usedMins >= limitMins))
                        MaterialTheme.colorScheme.error
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Text("Block", style = MaterialTheme.typography.labelSmall)
                  Spacer(Modifier.width(6.dp))
                  Switch(
                    checked = isBlocked,
                    onCheckedChange = { checked ->
                      viewModel.upsertAppRule(
                        packageName = app.packageName,
                        appName = app.appName,
                        isBlocked = checked,
                        dailyLimitMinutes = limitMins,
                        usedMinutesToday = usedMins,
                      )
                    },
                  )
                }
              }

              LinearProgressIndicator(
                progress = { if (isBlocked) 1f else progress },
                color =
                  if (isBlocked || progress >= 1f) MaterialTheme.colorScheme.error
                  else MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth(),
              )

              FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 30, 60, 120).forEach { mins ->
                  FilterChip(
                    selected = !isBlocked && limitMins == mins,
                    onClick = {
                      viewModel.upsertAppRule(
                        packageName = app.packageName,
                        appName = app.appName,
                        isBlocked = false,
                        dailyLimitMinutes = mins,
                        usedMinutesToday = usedMins,
                      )
                    },
                    label = { Text("${mins}m") },
                  )
                }
              }
            }
          }
        }
      }
    } else {
      // Inappropriate Content Filter Tab
      var newDomain by remember { mutableStateOf("") }
      var testUrl by remember { mutableStateOf("") }

      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        // SafeDNS Local VPN Shield Card
        item {
          Card(
            colors =
              CardDefaults.cardColors(
                containerColor =
                  if (safeDnsRunning) MaterialTheme.colorScheme.primaryContainer
                  else MaterialTheme.colorScheme.surface
              ),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(16.dp).fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f),
              ) {
                Icon(Icons.Rounded.VpnKey, contentDescription = null)
                Column {
                  Text("SafeDNS Local Content Shield", style = MaterialTheme.typography.titleMedium)
                  Text(
                    text =
                      if (safeDnsRunning) "Active: blocking adult, gambling & custom domains system-wide"
                      else "Enable on-device DNS filter (no external server)",
                    style = MaterialTheme.typography.bodySmall,
                  )
                }
              }
              Switch(
                checked = safeDnsRunning,
                onCheckedChange = { enable ->
                  if (enable) {
                    val prep = VpnService.prepare(context)
                    if (prep != null) {
                      vpnLauncher.launch(prep)
                    } else {
                      context.startService(Intent(context, SafeDnsVpnService::class.java))
                    }
                  } else {
                    context.startService(
                      Intent(context, SafeDnsVpnService::class.java).apply {
                        action = SafeDnsVpnService.ACTION_STOP
                      }
                    )
                  }
                },
              )
            }
          }
        }

        // Category Switches
        item {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              FilterSwitchRow(
                title = "Master Inappropriate Content Filter",
                subtitle = "Blocks adult, unsafe, and custom flagged domains",
                checked = activeChild.contentFilterEnabled,
                onCheckedChange = { viewModel.updateContentFilter(contentFilterEnabled = it) },
              )
              FilterSwitchRow(
                title = "Adult & Explicit Sites",
                subtitle = "18+ domains and explicit search keywords",
                checked = activeChild.blockAdult,
                onCheckedChange = { viewModel.updateContentFilter(blockAdult = it) },
              )
              FilterSwitchRow(
                title = "Gambling & Betting",
                subtitle = "Casinos, betting apps & real-money gaming sites",
                checked = activeChild.blockGambling,
                onCheckedChange = { viewModel.updateContentFilter(blockGambling = it) },
              )
              FilterSwitchRow(
                title = "Violence & Self-Harm",
                subtitle = "Gore, weapons & harmful communities",
                checked = activeChild.blockViolence,
                onCheckedChange = { viewModel.updateContentFilter(blockViolence = it) },
              )
              FilterSwitchRow(
                title = "Social Media Platforms",
                subtitle = "Instagram, TikTok, Snapchat, X, Reddit",
                checked = activeChild.blockSocial,
                onCheckedChange = { viewModel.updateContentFilter(blockSocial = it) },
              )
            }
          }
        }

        // Custom Blocked Domains / Keywords
        item {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Text("Custom Blocked Websites & Keywords", style = MaterialTheme.typography.titleMedium)
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                OutlinedTextField(
                  value = newDomain,
                  onValueChange = { newDomain = it },
                  label = { Text("Domain or keyword") },
                  placeholder = { Text("e.g., example.com") },
                  singleLine = true,
                  modifier = Modifier.weight(1f).testTag("custom_domain_input"),
                )
                Button(
                  onClick = {
                    if (newDomain.isNotBlank()) {
                      viewModel.addBlockedDomain(newDomain)
                      newDomain = ""
                    }
                  },
                  modifier = Modifier.testTag("add_domain_button"),
                ) {
                  Icon(Icons.Rounded.Add, contentDescription = "Block domain")
                }
              }

              FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                blockedDomains.forEach { rule ->
                  InputChip(
                    selected = true,
                    onClick = { viewModel.deleteBlockedDomain(rule.id) },
                    label = { Text(rule.domain) },
                    trailingIcon = {
                      Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Remove ${rule.domain}",
                        modifier = Modifier.size(16.dp),
                      )
                    },
                  )
                }
              }
            }
          }
        }

        // Interactive Safe URL & Content Tester
        item {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(Icons.Rounded.Public, contentDescription = null)
                Text("Safe Search / URL Inspector", style = MaterialTheme.typography.titleMedium)
              }
              OutlinedTextField(
                value = testUrl,
                onValueChange = { testUrl = it },
                label = { Text("Test website URL or keyword") },
                placeholder = { Text("e.g., https://bet365.com or khanacademy.org") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("safe_url_input"),
              )
              OutlinedButton(
                onClick = {
                  if (testUrl.isNotBlank()) viewModel.evaluateAndRecordUrl(testUrl)
                },
                modifier = Modifier.fillMaxWidth().testTag("check_url_button"),
              ) {
                Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Verify & Enforce Content Filter")
              }

              if (lastUrlCheck != null) {
                Surface(
                  shape = RoundedCornerShape(12.dp),
                  color =
                    if (lastUrlCheck.isBlocked) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.primaryContainer,
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                  ) {
                    Icon(
                      imageVector =
                        if (lastUrlCheck.isBlocked) Icons.Rounded.Block
                        else Icons.Rounded.CheckCircle,
                      contentDescription = null,
                    )
                    Column {
                      Text(
                        text =
                          if (lastUrlCheck.isBlocked) "BLOCKED (${lastUrlCheck.category})"
                          else "SAFE TO OPEN",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                      )
                      Text(text = lastUrlCheck.reason, style = MaterialTheme.typography.bodySmall)
                    }
                  }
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
private fun FilterSwitchRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
      Text(
        subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}

@Composable
fun BoxEmptyNotice(message: String) {
  Column(
    modifier = Modifier.fillMaxSize().padding(32.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(
      Icons.Rounded.Security,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(48.dp),
    )
    Spacer(Modifier.size(12.dp))
    Text(
      text = message,
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
