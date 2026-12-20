package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.HudViewModel
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.WatchStudioScreen
import com.example.ui.strings.AppStringsProvider
import com.example.ui.theme.FenixHudTheme

const val ROUTE_DASHBOARD = "dashboard"
const val ROUTE_STUDIO = "watch_studio"
const val ROUTE_SETTINGS = "settings"
const val ROUTE_LOGS = "logs"

private data class NavTabItem(
  val route: String,
  val label: String,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val testTag: String,
)

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      val viewModel: HudViewModel = viewModel()
      val effectiveSettings by viewModel.effectiveSettings.collectAsStateWithLifecycle()

      LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshPermissions()
      }

      FenixHudTheme(themeMode = effectiveSettings.themeMode) {
        FenixHudRoot(viewModel = viewModel)
      }
    }
  }
}

@Composable
private fun FenixHudRoot(viewModel: HudViewModel) {
  val context = LocalContext.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val effectiveSettings by viewModel.effectiveSettings.collectAsStateWithLifecycle()
  val nightModeStatus by viewModel.nightModeStatus.collectAsStateWithLifecycle()
  val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
  val watchStatus by viewModel.watchStatus.collectAsStateWithLifecycle()
  val isSimAutoPlaying by viewModel.isSimAutoPlaying.collectAsStateWithLifecycle()
  val isLiveTracking by viewModel.isLiveTrackingActive.collectAsStateWithLifecycle()
  val permissions by viewModel.permissions.collectAsStateWithLifecycle()
  val trips by viewModel.tripHistory.collectAsStateWithLifecycle()
  val logs by viewModel.logs.collectAsStateWithLifecycle()

  val strings = AppStringsProvider.forLanguage(settings.language)
  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = backStackEntry?.destination?.route ?: ROUTE_DASHBOARD

  val tabs =
    listOf(
      NavTabItem(
        route = ROUTE_DASHBOARD,
        label = strings.tabDashboard,
        selectedIcon = Icons.Filled.Navigation,
        unselectedIcon = Icons.Outlined.Navigation,
        testTag = "nav_tab_dashboard",
      ),
      NavTabItem(
        route = ROUTE_STUDIO,
        label = strings.tabStudio,
        selectedIcon = Icons.Filled.Watch,
        unselectedIcon = Icons.Outlined.Watch,
        testTag = "nav_tab_studio",
      ),
      NavTabItem(
        route = ROUTE_SETTINGS,
        label = strings.tabSettings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_tab_settings",
      ),
      NavTabItem(
        route = ROUTE_LOGS,
        label = strings.tabLogs,
        selectedIcon = Icons.Filled.Terminal,
        unselectedIcon = Icons.Outlined.Terminal,
        testTag = "nav_tab_logs",
      ),
    )

  fun navigateTo(route: String) {
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  Scaffold(
    modifier = Modifier.fillMaxSize(),
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
  ) { innerPadding ->
    BoxWithConstraints(
      modifier = Modifier.fillMaxSize().padding(innerPadding).statusBarsPadding()
    ) {
      val isWide = maxWidth >= 600.dp

      Row(modifier = Modifier.fillMaxSize()) {
        if (isWide) {
          NavigationRail(
            modifier = Modifier.fillMaxHeight().navigationBarsPadding(),
            containerColor = MaterialTheme.colorScheme.surface,
          ) {
            tabs.forEach { tab ->
              val selected = currentRoute == tab.route
              NavigationRailItem(
                selected = selected,
                onClick = { navigateTo(tab.route) },
                icon = {
                  Icon(
                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                    contentDescription = tab.label,
                  )
                },
                label = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.testTag(tab.testTag),
              )
            }
          }
        }

        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
          NavHost(
            navController = navController,
            startDestination = ROUTE_DASHBOARD,
            modifier = Modifier.fillMaxSize().widthIn(max = 720.dp).align(Alignment.TopCenter),
          ) {
            composable(ROUTE_DASHBOARD) {
              DashboardScreen(
                settings = settings,
                telemetry = telemetry,
                watchStatus = watchStatus,
                isSimAutoPlaying = isSimAutoPlaying,
                isLiveTrackingActive = isLiveTracking,
                permissions = permissions,
                trips = trips,
                strings = strings,
                onOpenMaps = { viewModel.openGoogleMaps(context) },
                onSelectScenario = viewModel::selectScenario,
                onToggleSimAutoPlay = viewModel::toggleSimAutoPlay,
                onToggleLiveGps = viewModel::toggleLiveGps,
                onContinueNextLeg = viewModel::triggerContinueNextLeg,
                onLaunchWatchApp = viewModel::launchWatchApp,
                onPingWatch = viewModel::pingWatch,
                onSaveTrip = viewModel::saveCurrentTripToHistory,
                onDeleteTrip = viewModel::deleteTrip,
                onClearTrips = viewModel::clearTripHistory,
                onNavigateToStudio = { navigateTo(ROUTE_STUDIO) },
                onNavigateToSettings = { navigateTo(ROUTE_SETTINGS) },
                onRefreshPermissions = viewModel::refreshPermissions,
              )
            }
            composable(ROUTE_STUDIO) {
              WatchStudioScreen(
                settings = settings,
                effectiveSettings = effectiveSettings,
                nightModeStatus = nightModeStatus,
                telemetry = telemetry,
                isSimAutoPlaying = isSimAutoPlaying,
                strings = strings,
                onSelectScenario = viewModel::selectScenario,
                onToggleSimAutoPlay = viewModel::toggleSimAutoPlay,
                onSelectHudStyle = viewModel::setHudStyle,
                onSelectColorTheme = viewModel::setColorTheme,
                onSelectTextPreset = viewModel::setTextPreset,
                onSyncNow = viewModel::syncNowToWatch,
              )
            }
            composable(ROUTE_SETTINGS) {
              SettingsScreen(
                settings = settings,
                nightModeStatus = nightModeStatus,
                permissions = permissions,
                strings = strings,
                onSetLanguage = viewModel::setLanguage,
                onSetThemeMode = viewModel::setThemeMode,
                onSetAutoNightEnabled = viewModel::setAutoNightEnabled,
                onSetAutoNightTrigger = viewModel::setAutoNightTrigger,
                onSetShowVectorMap = viewModel::setShowVectorMap,
                onSetMapZoomRadius = viewModel::setMapZoomRadius,
                onSetShowSpeed = viewModel::setShowSpeed,
                onSetSpeedUnit = viewModel::setSpeedUnit,
                onSetStripAccents = viewModel::setStripVietnameseAccents,
                onSetVibrationLevel = viewModel::setVibrationLevel,
                onSetAlertFar = viewModel::setAlertFar,
                onSetAlertNear = viewModel::setAlertNear,
                onSetUpdateInterval = viewModel::setUpdateInterval,
                onOpenNotificationSettings = { viewModel.openNotificationAccessSettings(context) },
                onOpenBatterySettings = { viewModel.openBatterySettings(context) },
                onOpenSystemBatteryList = { viewModel.openSystemBatteryOptimizationList(context) },
                onConfirmBatteryOem = viewModel::setBatteryOemConfirmed,
                onRefreshPermissions = viewModel::refreshPermissions,
              )
            }
            composable(ROUTE_LOGS) {
              LogsScreen(
                logs = logs,
                strings = strings,
                onPingWatch = viewModel::pingWatch,
                onLaunchWatchApp = viewModel::launchWatchApp,
                onReconnect = viewModel::reconnectWatch,
                onClearLogs = viewModel::clearLogs,
              )
            }
          }

          if (!isWide) {
            FloatingBottomNavBar(
              tabs = tabs,
              currentRoute = currentRoute,
              onSelect = ::navigateTo,
              modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun FloatingBottomNavBar(
  tabs: List<NavTabItem>,
  currentRoute: String,
  onSelect: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.padding(horizontal = 16.dp, vertical = 12.dp).widthIn(max = 520.dp).fillMaxWidth(),
    shape = RoundedCornerShape(30.dp),
    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
    tonalElevation = 8.dp,
    shadowElevation = 10.dp,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.SpaceEvenly,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      tabs.forEach { tab ->
        val selected = currentRoute == tab.route
        val bgColor =
          if (selected) MaterialTheme.colorScheme.primaryContainer
          else MaterialTheme.colorScheme.surface.copy(alpha = 0f)
        val contentColor =
          if (selected) MaterialTheme.colorScheme.onPrimaryContainer
          else MaterialTheme.colorScheme.onSurfaceVariant

        Row(
          modifier =
            Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(22.dp))
              .background(bgColor)
              .clickable { onSelect(tab.route) }
              .padding(horizontal = 8.dp, vertical = 10.dp)
              .testTag(tab.testTag),
          horizontalArrangement = Arrangement.Center,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
            contentDescription = tab.label,
            tint = contentColor,
            modifier = Modifier.size(20.dp),
          )
          if (selected) {
            Text(
              text = tab.label,
              style = MaterialTheme.typography.labelMedium,
              color = contentColor,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.padding(start = 6.dp),
            )
          }
        }
      }
    }
  }
}
