package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AppLanguage
import com.example.domain.model.HudSettings
import com.example.domain.model.HudStyle
import com.example.domain.model.SpeedUnit
import com.example.domain.model.TextPreset
import com.example.domain.model.ThemeMode
import com.example.domain.model.VibrationLevel
import com.example.domain.model.WatchColorTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.hudPrefsDataStore: DataStore<Preferences> by preferencesDataStore(name = "fenix_hud_prefs")

class SettingsDataStore(private val context: Context) {
  private object Keys {
    val LANGUAGE = stringPreferencesKey("language")
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val HUD_STYLE = intPreferencesKey("hud_style")
    val COLOR_THEME = intPreferencesKey("color_theme")
    val TEXT_PRESET = intPreferencesKey("text_preset")
    val SHOW_VECTOR_MAP = booleanPreferencesKey("show_vector_map")
    val MAP_ZOOM_RADIUS = intPreferencesKey("map_zoom_radius")
    val SHOW_SPEED = booleanPreferencesKey("show_speed")
    val SPEED_UNIT = intPreferencesKey("speed_unit")
    val STRIP_VN_ACCENTS = booleanPreferencesKey("strip_vn_accents")
    val VIBRATION_LEVEL = intPreferencesKey("vibration_level")
    val ALERT_FAR = intPreferencesKey("alert_far")
    val ALERT_NEAR = intPreferencesKey("alert_near")
    val UPDATE_INTERVAL = intPreferencesKey("update_interval")
    val BATTERY_OEM_CONFIRMED = booleanPreferencesKey("battery_oem_confirmed")
  }

  val settingsFlow: Flow<HudSettings> =
    context.hudPrefsDataStore.data.map { prefs ->
      HudSettings(
        language =
          if (prefs[Keys.LANGUAGE] == AppLanguage.EN.code) AppLanguage.EN else AppLanguage.VI,
        themeMode =
          runCatching { ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name) }
            .getOrDefault(ThemeMode.SYSTEM),
        hudStyle = HudStyle.fromId(prefs[Keys.HUD_STYLE] ?: HudStyle.MAP_AND_HUD.id),
        colorTheme =
          WatchColorTheme.fromId(prefs[Keys.COLOR_THEME] ?: WatchColorTheme.HIGH_CONTRAST_DARK.id),
        textPreset = TextPreset.fromId(prefs[Keys.TEXT_PRESET] ?: TextPreset.BALANCED.id),
        showVectorMap = prefs[Keys.SHOW_VECTOR_MAP] ?: true,
        mapZoomRadiusMeters = (prefs[Keys.MAP_ZOOM_RADIUS] ?: 200).coerceIn(100, 300),
        showSpeed = prefs[Keys.SHOW_SPEED] ?: true,
        speedUnit = SpeedUnit.fromId(prefs[Keys.SPEED_UNIT] ?: SpeedUnit.KMH.id),
        stripVietnameseAccents = prefs[Keys.STRIP_VN_ACCENTS] ?: true,
        vibrationLevel = VibrationLevel.fromId(prefs[Keys.VIBRATION_LEVEL] ?: VibrationLevel.STRONG.id),
        alertDistanceFarMeters = (prefs[Keys.ALERT_FAR] ?: 100).coerceIn(50, 200),
        alertDistanceNearMeters = (prefs[Keys.ALERT_NEAR] ?: 30).coerceIn(10, 80),
        updateIntervalSeconds = (prefs[Keys.UPDATE_INTERVAL] ?: 1).coerceIn(1, 3),
        batteryOemConfirmed = prefs[Keys.BATTERY_OEM_CONFIRMED] ?: false,
      )
    }

  suspend fun updateSettings(transform: (HudSettings) -> HudSettings) {
    context.hudPrefsDataStore.edit { prefs ->
      val current =
        HudSettings(
          language =
            if (prefs[Keys.LANGUAGE] == AppLanguage.EN.code) AppLanguage.EN else AppLanguage.VI,
          themeMode =
            runCatching { ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name) }
              .getOrDefault(ThemeMode.SYSTEM),
          hudStyle = HudStyle.fromId(prefs[Keys.HUD_STYLE] ?: HudStyle.MAP_AND_HUD.id),
          colorTheme =
            WatchColorTheme.fromId(prefs[Keys.COLOR_THEME] ?: WatchColorTheme.HIGH_CONTRAST_DARK.id),
          textPreset = TextPreset.fromId(prefs[Keys.TEXT_PRESET] ?: TextPreset.BALANCED.id),
          showVectorMap = prefs[Keys.SHOW_VECTOR_MAP] ?: true,
          mapZoomRadiusMeters = prefs[Keys.MAP_ZOOM_RADIUS] ?: 200,
          showSpeed = prefs[Keys.SHOW_SPEED] ?: true,
          speedUnit = SpeedUnit.fromId(prefs[Keys.SPEED_UNIT] ?: SpeedUnit.KMH.id),
          stripVietnameseAccents = prefs[Keys.STRIP_VN_ACCENTS] ?: true,
          vibrationLevel =
            VibrationLevel.fromId(prefs[Keys.VIBRATION_LEVEL] ?: VibrationLevel.STRONG.id),
          alertDistanceFarMeters = prefs[Keys.ALERT_FAR] ?: 100,
          alertDistanceNearMeters = prefs[Keys.ALERT_NEAR] ?: 30,
          updateIntervalSeconds = prefs[Keys.UPDATE_INTERVAL] ?: 1,
          batteryOemConfirmed = prefs[Keys.BATTERY_OEM_CONFIRMED] ?: false,
        )
      val next = transform(current)
      prefs[Keys.LANGUAGE] = next.language.code
      prefs[Keys.THEME_MODE] = next.themeMode.name
      prefs[Keys.HUD_STYLE] = next.hudStyle.id
      prefs[Keys.COLOR_THEME] = next.colorTheme.id
      prefs[Keys.TEXT_PRESET] = next.textPreset.id
      prefs[Keys.SHOW_VECTOR_MAP] = next.showVectorMap
      prefs[Keys.MAP_ZOOM_RADIUS] = next.mapZoomRadiusMeters
      prefs[Keys.SHOW_SPEED] = next.showSpeed
      prefs[Keys.SPEED_UNIT] = next.speedUnit.id
      prefs[Keys.STRIP_VN_ACCENTS] = next.stripVietnameseAccents
      prefs[Keys.VIBRATION_LEVEL] = next.vibrationLevel.id
      prefs[Keys.ALERT_FAR] = next.alertDistanceFarMeters
      prefs[Keys.ALERT_NEAR] = next.alertDistanceNearMeters
      prefs[Keys.UPDATE_INTERVAL] = next.updateIntervalSeconds
      prefs[Keys.BATTERY_OEM_CONFIRMED] = next.batteryOemConfirmed
    }
  }
}
