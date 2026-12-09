package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.Launch
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.TripHistoryEntity
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.HudSettings
import com.example.domain.model.NavTelemetry
import com.example.domain.model.PermissionStatus
import com.example.domain.model.SimScenario
import com.example.domain.model.SpeedUnit
import com.example.domain.model.WatchStatus
import com.example.domain.util.HudPacketCodec
import com.example.ui.strings.AppStringsProvider
import com.example.ui.strings.UiStrings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
  settings: HudSettings,
  telemetry: NavTelemetry,
  watchStatus: WatchStatus,
  isSimAutoPlaying: Boolean,
  isLiveTrackingActive: Boolean,
  permissions: PermissionStatus,
  trips: List<TripHistoryEntity>,
  strings: UiStrings,
  onOpenMaps: () -> Unit,
  onSelectScenario: (SimScenario) -> Unit,
  onToggleSimAutoPlay: () -> Unit,
  onToggleLiveGps: (Boolean) -> Unit,
  onContinueNextLeg: () -> Unit,
  onLaunchWatchApp: () -> Unit,
  onPingWatch: () -> Unit,
  onSaveTrip: () -> Unit,
  onDeleteTrip: (Long) -> Unit,
  onClearTrips: () -> Unit,
  onNavigateToStudio: () -> Unit,
  onNavigateToSettings: () -> Unit,
  onRefreshPermissions: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val locationLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
      val granted =
        result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
          result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
      onRefreshPermissions()
      if (granted) onToggleLiveGps(true)
    }

  val speedDisplay = HudPacketCodec.convertSpeed(telemetry.speedKmh, settings.speedUnit)
  val speedUnitLabel = if (settings.speedUnit == SpeedUnit.MPH) "mph" else "km/h"

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    // Header
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column {
          Text(
            text = strings.dashboardTitle,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
          )
          Text(
            text = strings.dashboardSubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Surface(
          onClick = onNavigateToStudio,
          shape = RoundedCornerShape(20.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          modifier = Modifier.testTag("dashboard_studio_shortcut"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = Icons.Default.Watch,
              contentDescription = strings.tabStudio,
              tint = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "240×240",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
          }
        }
      }
    }

    // Missing essential permissions prompt (Bluetooth / Notification Access)
    if (!permissions.bluetoothAccess || !permissions.notificationAccess) {
      item {
        Card(
          onClick = onNavigateToSettings,
          shape = MaterialTheme.shapes.large,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
          modifier = Modifier.fillMaxWidth().testTag("missing_perms_banner"),
        ) {
          Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = Icons.Default.Warning,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
              text = strings.missingPermsBanner,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }

    // Garmin Watch Status Card
    item {
      val statusColor =
        when (watchStatus.connectionStatus) {
          ConnectionStatus.CONNECTED -> MaterialTheme.colorScheme.tertiary
          ConnectionStatus.READY_SIMULATED -> MaterialTheme.colorScheme.primary
          ConnectionStatus.SEARCHING -> MaterialTheme.colorScheme.secondary
          else -> MaterialTheme.colorScheme.error
        }
      Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Box(
                modifier =
                  Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(statusColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Default.Watch,
                  contentDescription = watchStatus.deviceName,
                  tint = statusColor,
                )
              }
              Column {
                Text(
                  text = watchStatus.deviceName,
                  style = MaterialTheme.typography.titleMedium,
                )
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Box(
                    modifier = Modifier.size(8.dp).clip(CircleShape).background(statusColor)
                  )
                  Text(
                    text = AppStringsProvider.connectionLabel(watchStatus.connectionStatus, settings.language),
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColor,
                  )
                }
                Text(
                  text = watchStatus.lastAckSummary,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            StatMiniBox(
              label = strings.packetsSentLabel,
              value = watchStatus.packetsSent.toString(),
              modifier = Modifier.weight(1f),
            )
            StatMiniBox(
              label = strings.heartbeatLabel,
              value = watchStatus.lastHeartbeatText,
              modifier = Modifier.weight(1f),
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            OutlinedButton(
              onClick = onLaunchWatchApp,
              modifier = Modifier.weight(1f).testTag("dashboard_open_watch_app"),
              shape = MaterialTheme.shapes.medium,
            ) {
              Icon(Icons.AutoMirrored.Filled.Launch, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text(strings.openWatchApp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FilledTonalButton(
              onClick = onPingWatch,
              modifier = Modifier.weight(1f).testTag("dashboard_ping_watch"),
              shape = MaterialTheme.shapes.medium,
            ) {
              Icon(Icons.Default.Sensors, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text(strings.pingWatch, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      }
    }

    // Quick Controls: Open Google Maps & Live GPS
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Button(
          onClick = onOpenMaps,
          modifier = Modifier.weight(1f).height(52.dp).testTag("open_google_maps_button"),
          shape = MaterialTheme.shapes.medium,
        ) {
          Icon(Icons.Default.Map, contentDescription = strings.openGoogleMaps, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text(strings.openGoogleMaps, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        FilledTonalButton(
          onClick = {
            if (isLiveTrackingActive) {
              onToggleLiveGps(false)
            } else if (permissions.locationAccess) {
              onToggleLiveGps(true)
            } else {
              val req = buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                  add(Manifest.permission.POST_NOTIFICATIONS)
                }
              }.toTypedArray()
              locationLauncher.launch(req)
            }
          },
          modifier = Modifier.weight(1f).height(52.dp).testTag("toggle_live_gps_button"),
          shape = MaterialTheme.shapes.medium,
          colors =
            if (isLiveTrackingActive) {
              ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.2f),
                contentColor = MaterialTheme.colorScheme.tertiary,
              )
            } else {
              ButtonDefaults.filledTonalButtonColors()
            },
        ) {
          Icon(Icons.Default.GpsFixed, contentDescription = strings.gpsLiveStart, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text(
            text = if (isLiveTrackingActive) strings.gpsLiveStop else strings.gpsLiveStart,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }

    // Active Telemetry Summary Card
    item {
      Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(strings.telemetryCardTitle, style = MaterialTheme.typography.titleMedium)
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = MaterialTheme.colorScheme.primaryContainer,
            ) {
              Text(
                text = AppStringsProvider.maneuverText(telemetry.maneuver, settings.language),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
              )
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = telemetry.distanceText,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = telemetry.streetName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Column(horizontalAlignment = Alignment.End) {
              Text(
                text = "$speedDisplay $speedUnitLabel",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.secondary,
              )
              Text(
                text = "${telemetry.remainingDistanceText} · ETA ${telemetry.etaText}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }

          if (telemetry.hasNextLegPrompt) {
            Button(
              onClick = onContinueNextLeg,
              modifier = Modifier.fillMaxWidth().testTag("continue_next_leg_button"),
              colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
            ) {
              Text(strings.continueNextLeg)
              Spacer(Modifier.width(6.dp))
              Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
            }
          }
        }
      }
    }

    // 4 Simulation Scenarios
    item {
      Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(strings.simSectionTitle, style = MaterialTheme.typography.titleMedium)
            FilledTonalButton(
              onClick = onToggleSimAutoPlay,
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
              modifier = Modifier.testTag("sim_autoplay_button"),
            ) {
              Icon(
                imageVector = if (isSimAutoPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.width(4.dp))
              Text(if (isSimAutoPlaying) strings.simAutoPlayStop else strings.simAutoPlayStart)
            }
          }

          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            SimScenario.entries.forEach { scenario ->
              val selected = telemetry.isSimulated && telemetry.activeScenario == scenario
              FilterChip(
                selected = selected,
                onClick = { onSelectScenario(scenario) },
                label = { Text(AppStringsProvider.scenarioLabel(scenario, settings.language)) },
                modifier = Modifier.testTag("scenario_chip_${scenario.id}"),
              )
            }
          }
        }
      }
    }

    // Trip History Header
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(strings.historyTitle, style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          OutlinedButton(
            onClick = onSaveTrip,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier.testTag("save_trip_button"),
          ) {
            Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(strings.historySaveCurrent)
          }
          if (trips.isNotEmpty()) {
            TextButton(onClick = onClearTrips) { Text(strings.historyClear) }
          }
        }
      }
    }

    if (trips.isEmpty()) {
      item {
        Card(
          shape = MaterialTheme.shapes.medium,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Icon(
              Icons.AutoMirrored.Filled.DirectionsBike,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = strings.historyEmpty,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    } else {
      items(trips, key = { it.id }) { trip ->
        val dateText = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(trip.startedAtMs))
        Card(
          shape = MaterialTheme.shapes.medium,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = trip.destination,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = "$dateText · ${trip.distanceKm} km · ${trip.durationMinutes} min · ${trip.avgSpeedKmh} km/h",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            IconButton(onClick = { onDeleteTrip(trip.id) }) {
              Icon(
                Icons.Default.Delete,
                contentDescription = "Delete trip",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun StatMiniBox(label: String, value: String, modifier: Modifier = Modifier) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
  ) {
    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
      Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Spacer(Modifier.height(2.dp))
      Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
  }
}
