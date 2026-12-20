package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.HudSettings
import com.example.domain.model.HudStyle
import com.example.domain.model.NavTelemetry
import com.example.domain.model.NightModeStatus
import com.example.domain.model.SimScenario
import com.example.domain.model.TextPreset
import com.example.domain.model.WatchColorTheme
import com.example.ui.components.FenixWatchPreview
import com.example.ui.strings.AppStringsProvider
import com.example.ui.strings.UiStrings
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WatchStudioScreen(
  settings: HudSettings,
  effectiveSettings: HudSettings,
  nightModeStatus: NightModeStatus,
  telemetry: NavTelemetry,
  isSimAutoPlaying: Boolean,
  strings: UiStrings,
  onSelectScenario: (SimScenario) -> Unit,
  onToggleSimAutoPlay: () -> Unit,
  onSelectHudStyle: (HudStyle) -> Unit,
  onSelectColorTheme: (WatchColorTheme) -> Unit,
  onSelectTextPreset: (TextPreset) -> Unit,
  onSyncNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var showSyncedBanner by remember { mutableStateOf(false) }

  LaunchedEffect(showSyncedBanner) {
    if (showSyncedBanner) {
      delay(2200L)
      showSyncedBanner = false
    }
  }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(strings.studioTitle, style = MaterialTheme.typography.headlineMedium)
          Text(
            strings.studioSubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        FilledTonalIconButton(
          onClick = onToggleSimAutoPlay,
          modifier = Modifier.testTag("studio_autoplay_button"),
        ) {
          Icon(
            imageVector = if (isSimAutoPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = if (isSimAutoPlaying) strings.simAutoPlayStop else strings.simAutoPlayStart,
          )
        }
      }
    }

    // Live 240x240 Garmin fēnix 5 Plus Interactive Bezel Preview
    item {
      Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp, horizontal = 14.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          if (settings.autoNightEnabled && nightModeStatus.isNightActive) {
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.primaryContainer,
              modifier = Modifier.testTag("studio_night_mip_badge"),
            ) {
              Text(
                text = strings.nightMipStudioBadge,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
              )
            }
          }

          FenixWatchPreview(
            telemetry = telemetry,
            settings = effectiveSettings,
            modifier = Modifier.fillMaxWidth(0.78f),
          )

          // Scenario quick switcher right under the watch so users see immediate updates
          Text(
            text = strings.studioScenarioChipTitle,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            SimScenario.entries.forEach { scenario ->
              val selected = telemetry.isSimulated && telemetry.activeScenario == scenario
              FilterChip(
                selected = selected,
                onClick = { onSelectScenario(scenario) },
                label = { Text(AppStringsProvider.scenarioLabel(scenario, settings.language)) },
                modifier = Modifier.testTag("studio_scenario_${scenario.id}"),
              )
            }
          }
        }
      }
    }

    // HUD Style Selector (4 styles)
    item {
      Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(strings.hudStyleTitle, style = MaterialTheme.typography.titleMedium)
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HudStyle.entries.forEach { style ->
              val selected = settings.hudStyle == style
              Surface(
                onClick = { onSelectHudStyle(style) },
                shape = RoundedCornerShape(14.dp),
                color =
                  if (selected) MaterialTheme.colorScheme.primaryContainer
                  else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border =
                  if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                  else null,
                modifier = Modifier.fillMaxWidth().testTag("hud_style_${style.id}"),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(
                    text = AppStringsProvider.hudStyleLabel(style, settings.language),
                    style = MaterialTheme.typography.bodyLarge,
                    color =
                      if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                      else MaterialTheme.colorScheme.onSurface,
                  )
                  if (selected) {
                    Icon(
                      Icons.Default.CheckCircle,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.size(20.dp),
                    )
                  }
                }
              }
            }
          }
        }
      }
    }

    // Watch MIP Color Theme Selector (4 themes including Night Ultra MIP)
    item {
      Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(strings.colorThemeTitle, style = MaterialTheme.typography.titleMedium)
          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            maxItemsInEachRow = 2,
          ) {
            WatchColorTheme.entries.forEach { theme ->
              val selected = settings.colorTheme == theme
              val (swatchBg, swatchAccent) =
                when (theme) {
                  WatchColorTheme.HIGH_CONTRAST_DARK -> Color(0xFF000000) to Color(0xFF00E5FF)
                  WatchColorTheme.DAYLIGHT_WHITE -> Color(0xFFF8FAFC) to Color(0xFF0057B8)
                  WatchColorTheme.TACTICAL_GREEN -> Color(0xFF050F07) to Color(0xFF4ADE80)
                  WatchColorTheme.NIGHT_ULTRA_MIP -> Color(0xFF000000) to Color(0xFFFFD600)
                }
              Column(
                modifier =
                  Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                      if (selected) MaterialTheme.colorScheme.primaryContainer
                      else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    )
                    .border(
                      width = if (selected) 1.5.dp else 1.dp,
                      color =
                        if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                      shape = RoundedCornerShape(14.dp),
                    )
                    .clickable { onSelectColorTheme(theme) }
                    .padding(10.dp)
                    .testTag("watch_color_${theme.id}"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Box(
                  modifier =
                    Modifier
                      .size(34.dp)
                      .clip(CircleShape)
                      .background(swatchBg)
                      .border(3.dp, swatchAccent, CircleShape)
                )
                Text(
                  text = AppStringsProvider.colorThemeLabel(theme, settings.language),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 2,
                )
              }
            }
          }
        }
      }
    }

    // Text Preset Chips (4 presets)
    item {
      Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(strings.textPresetTitle, style = MaterialTheme.typography.titleMedium)
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            TextPreset.entries.forEach { preset ->
              FilterChip(
                selected = settings.textPreset == preset,
                onClick = { onSelectTextPreset(preset) },
                label = { Text(AppStringsProvider.textPresetLabel(preset, settings.language)) },
                modifier = Modifier.testTag("text_preset_${preset.id}"),
              )
            }
          }
        }
      }
    }

    // Sync Now Button
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = {
            onSyncNow()
            showSyncedBanner = true
          },
          modifier = Modifier.fillMaxWidth().height(54.dp).testTag("sync_watch_now_button"),
          shape = MaterialTheme.shapes.medium,
        ) {
          Icon(Icons.Default.Sync, contentDescription = null)
          Spacer(Modifier.width(8.dp))
          Text(strings.syncNowButton, style = MaterialTheme.typography.titleMedium)
        }
        AnimatedVisibility(visible = showSyncedBanner) {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = strings.syncedToast,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.tertiary,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
          }
        }
      }
    }
  }
}
