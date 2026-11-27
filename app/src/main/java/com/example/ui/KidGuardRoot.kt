package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ChildCare
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.data.local.AppPreferencesStore
import com.example.data.local.DeviceRole
import com.example.data.local.KidGuardDatabase
import com.example.data.repository.KidGuardRepository
import com.example.service.KidGuardMonitoringService
import com.example.service.NetworkMonitor
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.authStateFlow
import com.example.ui.auth.signOut
import com.example.ui.screens.ActivityLogsScreen
import com.example.ui.screens.AppsAndFilterScreen
import com.example.ui.screens.ChildCompanionScreen
import com.example.ui.screens.DeviceCheckInScreen
import com.example.ui.screens.OverviewLocationScreen
import com.example.viewmodel.KidGuardViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

const val ROUTE_LOCATION = "location_overview"
const val ROUTE_APPS = "apps_and_filter"
const val ROUTE_LOGS = "activity_logs"
const val ROUTE_CHECKIN = "device_checkin"
const val ROUTE_CHILD = "child_companion"

private data class NavTab(
  val route: String,
  val label: String,
  val icon: ImageVector,
)

private val parentTabs =
  listOf(
    NavTab(ROUTE_LOCATION, "Location", Icons.Rounded.LocationOn),
    NavTab(ROUTE_APPS, "Apps & Filter", Icons.Rounded.Apps),
    NavTab(ROUTE_LOGS, "Alerts & Calls", Icons.Rounded.Notifications),
    NavTab(ROUTE_CHECKIN, "Check-In", Icons.Rounded.CameraAlt),
  )

@Composable
fun KidGuardRoot(auth: FirebaseAuth = Firebase.auth) {
  val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
  val user = currentUser
  if (user == null) {
    AuthScreen(onAuthSuccess = {})
  } else {
    key(user.uid) { KidGuardAuthenticatedShell(user = user) }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KidGuardAuthenticatedShell(user: FirebaseUser) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val credentialManager = remember(context) { CredentialManager.create(context) }

  val viewModel: KidGuardViewModel =
    viewModel(
      key = user.uid,
      factory =
        viewModelFactory {
          initializer {
            val app = checkNotNull(this[APPLICATION_KEY]) { "APPLICATION_KEY missing" }
            val databaseId = app.getString(R.string.firestore_database_id)
            val db = FirebaseFirestore.getInstance(databaseId)
            val dao = KidGuardDatabase.getInstance(app).offlineQueueDao()
            val repo = KidGuardRepository(db = db, auth = Firebase.auth, offlineDao = dao)
            val prefs = AppPreferencesStore(app)
            val networkMonitor = NetworkMonitor(app)
            KidGuardViewModel(
              repository = repo,
              offlineDao = dao,
              prefs = prefs,
              networkMonitor = networkMonitor,
              currentUserId = user.uid,
            )
          }
        },
    )

  LaunchedEffect(user.uid) {
    viewModel.ensureAccountInitialized(
      displayName = user.displayName ?: "Parent Guardian",
      email = user.email ?: "",
    )
  }

  val roleState by viewModel.deviceRole.collectAsStateWithLifecycle()
  val role = roleState
  if (role == null) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      CircularProgressIndicator()
    }
    return
  }

  val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
  val syncSummary by viewModel.offlineSyncSummary.collectAsStateWithLifecycle()
  val childrenState by viewModel.childrenState.collectAsStateWithLifecycle()
  val activeChild by viewModel.activeChild.collectAsStateWithLifecycle()
  val locations by viewModel.locations.collectAsStateWithLifecycle()
  val appRules by viewModel.appRules.collectAsStateWithLifecycle()
  val notifications by viewModel.notifications.collectAsStateWithLifecycle()
  val callLogs by viewModel.callLogs.collectAsStateWithLifecycle()
  val blockedEvents by viewModel.blockedEvents.collectAsStateWithLifecycle()
  val checkIns by viewModel.checkIns.collectAsStateWithLifecycle()
  val blockedDomains by viewModel.blockedDomains.collectAsStateWithLifecycle()
  val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
  val liveMicDb by viewModel.liveMicDb.collectAsStateWithLifecycle()
  val lastUrlCheck by viewModel.lastUrlCheck.collectAsStateWithLifecycle()
  val localNotifs by viewModel.localNotifications.collectAsStateWithLifecycle()
  val localCalls by viewModel.localCallLogs.collectAsStateWithLifecycle()
  val statusMsg by viewModel.statusMessage.collectAsStateWithLifecycle()
  val parentPin by viewModel.parentPin.collectAsStateWithLifecycle()

  val snackbarHostState = remember { SnackbarHostState() }
  LaunchedEffect(statusMsg) {
    val msg = statusMsg
    if (!msg.isNullOrBlank()) {
      snackbarHostState.showSnackbar(msg)
      viewModel.clearStatusMessage()
    }
  }

  // Ensure foreground monitoring service runs automatically whenever app starts in Child Mode
  LaunchedEffect(role) {
    if (role == DeviceRole.CHILD) {
      try {
        KidGuardMonitoringService.start(context)
      } catch (_: Exception) {}
    }
  }

  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentDestination = backStackEntry?.destination
  val currentRoute = currentDestination?.route

  LaunchedEffect(role) {
    if (role == DeviceRole.CHILD && currentRoute != ROUTE_CHILD && currentRoute != ROUTE_CHECKIN) {
      navController.navigate(ROUTE_CHILD) {
        popUpTo(navController.graph.id) { inclusive = true }
        launchSingleTop = true
      }
    } else if (role == DeviceRole.PARENT && currentRoute == ROUTE_CHILD) {
      navController.navigate(ROUTE_LOCATION) {
        popUpTo(navController.graph.id) { inclusive = true }
        launchSingleTop = true
      }
    }
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val isExpanded = maxWidth >= 600.dp

    Scaffold(
      snackbarHost = { SnackbarHost(snackbarHostState) },
      topBar = {
        TopAppBar(
          navigationIcon = {
            if (role == DeviceRole.CHILD && currentRoute == ROUTE_CHECKIN) {
              IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to Child Mode")
              }
            }
          },
          title = {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector =
                  if (role == DeviceRole.CHILD) Icons.Rounded.ChildCare else Icons.Rounded.Shield,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
              )
              Text(
                text = if (role == DeviceRole.CHILD) "KidGuard Child" else "KidGuard",
                style = MaterialTheme.typography.titleLarge,
              )
            }
          },
          actions = {
            // Connectivity & Offline Queue Chip
            Surface(
              shape = RoundedCornerShape(20.dp),
              color =
                if (!isOnline) MaterialTheme.colorScheme.tertiaryContainer
                else if (syncSummary.totalPending > 0) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.primaryContainer,
              onClick = { viewModel.flushOfflineQueueNow() },
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Icon(
                  imageVector = if (isOnline) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                  contentDescription = "Connectivity status",
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  text =
                    if (!isOnline) "Offline (${syncSummary.totalPending})"
                    else if (syncSummary.totalPending > 0) "Sync ${syncSummary.totalPending}"
                    else "Live",
                  style = MaterialTheme.typography.labelSmall,
                )
              }
            }

            Spacer(Modifier.width(6.dp))

            if (role == DeviceRole.PARENT) {
              AssistChip(
                onClick = { viewModel.switchRole(DeviceRole.CHILD, context) },
                label = { Text("Child Mode") },
                modifier = Modifier.testTag("switch_to_child_chip"),
              )
            }

            IconButton(
              onClick = {
                KidGuardMonitoringService.stop(context)
                signOut(credentialManager, scope)
              },
              modifier = Modifier.testTag("sign_out_button"),
            ) {
              Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = "Sign out")
            }
          },
          colors =
            TopAppBarDefaults.topAppBarColors(
              containerColor = MaterialTheme.colorScheme.background
            ),
        )
      },
      bottomBar = {
        if (!isExpanded && role == DeviceRole.PARENT) {
          NavigationBar(windowInsets = WindowInsets.navigationBars) {
            parentTabs.forEach { tab ->
              val selected =
                currentDestination?.hierarchy?.any { it.route == tab.route } == true
              NavigationBarItem(
                selected = selected,
                onClick = {
                  navController.navigate(tab.route) {
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                  }
                },
                icon = { Icon(tab.icon, contentDescription = tab.label) },
                label = { Text(tab.label) },
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        if (isExpanded && role == DeviceRole.PARENT) {
          NavigationRail {
            parentTabs.forEach { tab ->
              val selected =
                currentDestination?.hierarchy?.any { it.route == tab.route } == true
              NavigationRailItem(
                selected = selected,
                onClick = {
                  navController.navigate(tab.route) {
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                  }
                },
                icon = { Icon(tab.icon, contentDescription = tab.label) },
                label = { Text(tab.label) },
              )
            }
          }
        }

        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
          NavHost(
            navController = navController,
            startDestination =
              if (role == DeviceRole.CHILD) ROUTE_CHILD else ROUTE_LOCATION,
            modifier = Modifier.widthIn(max = 760.dp).fillMaxSize(),
          ) {
            composable(ROUTE_LOCATION) {
              OverviewLocationScreen(
                viewModel = viewModel,
                childrenState = childrenState,
                activeChild = activeChild,
                locations = locations,
                notifCount = notifications.size,
                callCount = callLogs.size,
                blockedCount = blockedEvents.size,
                syncSummary = syncSummary,
                isOnline = isOnline,
              )
            }
            composable(ROUTE_APPS) {
              AppsAndFilterScreen(
                viewModel = viewModel,
                activeChild = activeChild,
                appRules = appRules,
                installedApps = installedApps,
                blockedDomains = blockedDomains,
                lastUrlCheck = lastUrlCheck,
              )
            }
            composable(ROUTE_LOGS) {
              ActivityLogsScreen(
                viewModel = viewModel,
                activeChild = activeChild,
                notifications = notifications,
                callLogs = callLogs,
                blockedEvents = blockedEvents,
                localPendingNotifs = localNotifs,
                localPendingCalls = localCalls,
                syncSummary = syncSummary,
                isOnline = isOnline,
              )
            }
            composable(ROUTE_CHECKIN) {
              DeviceCheckInScreen(
                viewModel = viewModel,
                activeChild = activeChild,
                checkIns = checkIns,
                liveMicDb = liveMicDb,
              )
            }
            composable(ROUTE_CHILD) {
              ChildCompanionScreen(
                viewModel = viewModel,
                activeChild = activeChild,
                syncSummary = syncSummary,
                isOnline = isOnline,
                parentPin = parentPin,
                onOpenCheckInTab = {
                  navController.navigate(ROUTE_CHECKIN) { launchSingleTop = true }
                },
              )
            }
          }
        }
      }
    }
  }
}
