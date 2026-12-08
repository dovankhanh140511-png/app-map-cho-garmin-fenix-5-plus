package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.AppLanguage
import com.example.domain.model.HudSettings
import com.example.domain.model.PermissionStatus
import com.example.domain.model.SpeedUnit
import com.example.domain.model.ThemeMode
import com.example.domain.model.VibrationLevel
import com.example.ui.strings.AppStringsProvider
import com.example.ui.strings.UiStrings
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
  settings: HudSettings,
  permissions: PermissionStatus,
  strings: UiStrings,
  onSetLanguage: (AppLanguage) -> Unit,
  onSetThemeMode: (ThemeMode) -> Unit,
  onSetShowVectorMap: (Boolean) -> Unit,
  onSetMapZoomRadius: (Int) -> Unit,
  onSetShowSpeed: (Boolean) -> Unit,
  onSetSpeedUnit: (SpeedUnit) -> Unit,
  onSetStripAccents: (Boolean) -> Unit,
  onSetVibrationLevel: (VibrationLevel) -> Unit,
  onSetAlertFar: (Int) -> Unit,
  onSetAlertNear: (Int) -> Unit,
  onSetUpdateInterval: (Int) -> Unit,
  onOpenNotificationSettings: () -> Unit,
  onOpenBatterySettings: () -> Unit,
  onRefreshPermissions: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val locationLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
      onRefreshPermissions()
    }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Text(strings.settingsTitle, style = MaterialTheme.typography.headlineMedium)
    }

    // Appearance & Language
    item {
      SectionCard(title = strings.settingsAppearanceSection) {
        Text(strings.languageLabel, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = settings.language == AppLanguage.VI,
            onClick = { onSetLanguage(AppLanguage.VI) },
            label = { Text("Tiếng Việt") },
            modifier = Modifier.testTag("lang_vi_chip"),
          )
          FilterChip(
            selected = settings.language == AppLanguage.EN,
            onClick = { onSetLanguage(AppLanguage.EN) },
            label = { Text("English") },
            modifier = Modifier.testTag("lang_en_chip"),
          )
        }

        Spacer(Modifier.height(6.dp))
        Text(strings.themeModeLabel, style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          ThemeMode.entries.forEach { mode ->
            FilterChip(
              selected = settings.themeMode == mode,
              onClick = { onSetThemeMode(mode) },
              label = { Text(AppStringsProvider.themeModeLabel(mode, settings.language)) },
              modifier = Modifier.testTag("theme_mode_${mode.name}"),
            )
          }
        }
      }
    }

    // Vector Map & Speed
    item {
      SectionCard(title = strings.mapSpeedSection) {
        ToggleRow(
          title = strings.showVectorMapLabel,
          subtitle = strings.showVectorMapDesc,
          checked = settings.showVectorMap,
          onCheckedChange = onSetShowVectorMap,
          tag = "switch_vector_map",
        )

        Column {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(strings.zoomRadiusLabel, style = MaterialTheme.typography.bodyLarge)
            Text(
              "${settings.mapZoomRadiusMeters} m",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.primary,
            )
          }
          Slider(
            value = settings.mapZoomRadiusMeters.toFloat(),
            onValueChange = { onSetMapZoomRadius((it / 25f).roundToInt() * 25) },
            valueRange = 100f..300f,
            steps = 7,
            modifier = Modifier.testTag("slider_zoom_radius"),
          )
        }

        ToggleRow(
          title = strings.showSpeedLabel,
          subtitle = null,
          checked = settings.showSpeed,
          onCheckedChange = onSetShowSpeed,
          tag = "switch_show_speed",
        )

        Text(strings.speedUnitLabel, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = settings.speedUnit == SpeedUnit.KMH,
            onClick = { onSetSpeedUnit(SpeedUnit.KMH) },
            label = { Text("km/h") },
            modifier = Modifier.testTag("unit_kmh_chip"),
          )
          FilterChip(
            selected = settings.speedUnit == SpeedUnit.MPH,
            onClick = { onSetSpeedUnit(SpeedUnit.MPH) },
            label = { Text("mph") },
            modifier = Modifier.testTag("unit_mph_chip"),
          )
        }

        ToggleRow(
          title = strings.stripAccentsLabel,
          subtitle = strings.stripAccentsDesc,
          checked = settings.stripVietnameseAccents,
          onCheckedChange = onSetStripAccents,
          tag = "switch_strip_accents",
        )
      }
    }

    // Vibration Alerts & Battery Adaptive Rate
    item {
      SectionCard(title = strings.alertsPowerSection) {
        Text(strings.vibrationLevelLabel, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          VibrationLevel.entries.forEach { lvl ->
            FilterChip(
              selected = settings.vibrationLevel == lvl,
              onClick = { onSetVibrationLevel(lvl) },
              label = { Text(AppStringsProvider.vibrationLabel(lvl, settings.language)) },
              modifier = Modifier.testTag("vib_level_${lvl.id}"),
            )
          }
        }

        Column {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(strings.alertFarLabel, style = MaterialTheme.typography.bodyLarge)
            Text(
              "${settings.alertDistanceFarMeters} m",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.primary,
            )
          }
          Slider(
            value = settings.alertDistanceFarMeters.toFloat(),
            onValueChange = { onSetAlertFar((it / 10f).roundToInt() * 10) },
            valueRange = 50f..200f,
            steps = 14,
          )
        }

        Column {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(strings.alertNearLabel, style = MaterialTheme.typography.bodyLarge)
            Text(
              "${settings.alertDistanceNearMeters} m",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.primary,
            )
          }
          Slider(
            value = settings.alertDistanceNearMeters.toFloat(),
            onValueChange = { onSetAlertNear((it / 5f).roundToInt() * 5) },
            valueRange = 15f..60f,
            steps = 8,
          )
        }

        Text(strings.updateRateLabel, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(1, 2, 3).forEach { sec ->
            FilterChip(
              selected = settings.updateIntervalSeconds == sec,
              onClick = { onSetUpdateInterval(sec) },
              label = { Text("${sec}s") },
              modifier = Modifier.testTag("rate_${sec}s_chip"),
            )
          }
        }
        Text(
          text = strings.updateRateStationaryNote,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    // Permissions (ColorOS / Android 14-16 safe)
    item {
      SectionCard(title = strings.permissionsSection) {
        PermissionRow(
          title = strings.permNotificationTitle,
          granted = permissions.notificationAccess,
          strings = strings,
          onClick = onOpenNotificationSettings,
          tag = "perm_notification_button",
        )
        PermissionRow(
          title = strings.permLocationTitle,
          granted = permissions.locationAccess,
          strings = strings,
          onClick = {
            locationLauncher.launch(
              arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
              )
            )
          },
          tag = "perm_location_button",
        )
        PermissionRow(
          title = strings.permBatteryTitle,
          granted = permissions.batteryUnrestricted,
          strings = strings,
          onClick = onOpenBatterySettings,
          tag = "perm_battery_button",
        )
      }
    }
  }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
  Card(
    shape = MaterialTheme.shapes.large,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
  ) {
    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
      content()
    }
  }
}

@Composable
private fun ToggleRow(
  title: String,
  subtitle: String?,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  tag: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title, style = MaterialTheme.typography.bodyLarge)
      if (!subtitle.isNullOrBlank()) {
        Text(
          subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = Modifier.testTag(tag),
    )
  }
}

@Composable
private fun PermissionRow(
  title: String,
  granted: Boolean,
  strings: UiStrings,
  onClick: () -> Unit,
  tag: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
      Text(title, style = MaterialTheme.typography.bodyLarge)
      Surface(
        shape = RoundedCornerShape(8.dp),
        color =
          if (granted) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)
          else MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
      ) {
        Text(
          text = if (granted) strings.permGranted else strings.permMissing,
          style = MaterialTheme.typography.labelSmall,
          color =
            if (granted) MaterialTheme.colorScheme.tertiary
            else MaterialTheme.colorScheme.secondary,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
      }
    }
    OutlinedButton(onClick = onClick, modifier = Modifier.testTag(tag)) {
      Text(strings.permConfigure)
    }
  }
}
