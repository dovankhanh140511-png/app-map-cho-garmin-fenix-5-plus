package com.example.ui

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.TripHistoryEntity
import com.example.domain.model.AppLanguage
import com.example.domain.model.AutoNightTrigger
import com.example.domain.model.HudSettings
import com.example.domain.model.HudStyle
import com.example.domain.model.NightModeStatus
import com.example.domain.model.PacketLogEntry
import com.example.domain.model.PermissionStatus
import com.example.domain.model.SimScenario
import com.example.domain.model.SpeedUnit
import com.example.domain.model.TextPreset
import com.example.domain.model.ThemeMode
import com.example.domain.model.VibrationLevel
import com.example.domain.model.WatchColorTheme
import com.example.domain.model.WatchStatus
import com.example.domain.util.NightModeEvaluator
import com.example.service.HudNavigationService
import com.example.service.MapsNotificationListenerService
import com.example.service.NavStateBus
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class HudViewModel(application: Application) : AndroidViewModel(application) {
  init {
    NavStateBus.ensureInitialized(application.applicationContext)
    prewarmLocation()
  }

  val settings: StateFlow<HudSettings> = NavStateBus.settings
  val nightModeStatus: StateFlow<NightModeStatus> = NavStateBus.nightModeStatus
  val effectiveSettings: StateFlow<HudSettings> =
    combine(settings, nightModeStatus) { raw, night ->
      NightModeEvaluator.effectiveSettings(raw, night)
    }.stateIn(
      scope = viewModelScope,
      started = SharingStarted.Eagerly,
      initialValue = NightModeEvaluator.effectiveSettings(settings.value, nightModeStatus.value),
    )
  val telemetry = NavStateBus.telemetry
  val isLiveTrackingActive = NavStateBus.isLiveTrackingActive
  val watchStatus: StateFlow<WatchStatus> = NavStateBus.connectIqBridge.watchStatus
  val logs: StateFlow<List<PacketLogEntry>> = NavStateBus.connectIqBridge.logs

  val tripHistory: StateFlow<List<TripHistoryEntity>> =
    NavStateBus.tripRepository.allTrips.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = emptyList(),
    )

  private val _isSimAutoPlaying = MutableStateFlow(false)
  val isSimAutoPlaying: StateFlow<Boolean> = _isSimAutoPlaying.asStateFlow()

  private val _permissions =
    MutableStateFlow(readPermissionStatus(application, NavStateBus.settings.value.batteryOemConfirmed))
  val permissions: StateFlow<PermissionStatus> = _permissions.asStateFlow()

  private var simLoopJob: Job? = null
  private var settingsSyncJob: Job? = null

  init {
    viewModelScope.launch {
      NavStateBus.settings.collect { loaded ->
        _permissions.value = readPermissionStatus(getApplication(), loaded.batteryOemConfirmed)
      }
    }
    viewModelScope.launch {
      while (isActive) {
        delay(60_000L)
        NavStateBus.refreshNightMode(forcePushIfChanged = true)
      }
    }
  }

  fun refreshPermissions() {
    val app = getApplication<Application>()
    val status = readPermissionStatus(app, NavStateBus.settings.value.batteryOemConfirmed)
    _permissions.value = status
    NavStateBus.refreshNightMode(forcePushIfChanged = true)
    if (status.locationAccess) {
      prewarmLocation()
    }
    viewModelScope.launch(Dispatchers.IO) {
      if (status.notificationAccess) {
        MapsNotificationListenerService.tryRequestRebind(app)
      }
      if (status.bluetoothAccess) {
        NavStateBus.refreshWatchConnection()
      }
    }
  }

  private fun prewarmLocation() {
    val app = getApplication<Application>()
    val hasFine =
      ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    val hasCoarse =
      ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    if (hasFine || hasCoarse) {
      try {
        val client = LocationServices.getFusedLocationProviderClient(app)
        client.lastLocation.addOnSuccessListener { loc ->
          if (loc != null) {
            NavStateBus.prewarmLocation(loc.latitude, loc.longitude)
          } else {
            client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
              .addOnSuccessListener { fresh ->
                if (fresh != null) {
                  NavStateBus.prewarmLocation(fresh.latitude, fresh.longitude)
                }
              }
          }
        }
      } catch (_: Throwable) {
      }
    }
  }

  fun selectScenario(scenario: SimScenario) {
    NavStateBus.selectSimScenario(scenario)
  }

  fun toggleSimAutoPlay() {
    val next = !_isSimAutoPlaying.value
    _isSimAutoPlaying.value = next
    simLoopJob?.cancel()
    if (next) {
      simLoopJob =
        viewModelScope.launch {
          while (isActive) {
            delay(1000L)
            NavStateBus.stepSimulationTick()
          }
        }
    }
  }

  fun toggleLiveGps(hasLocationPerm: Boolean) {
    val ctx = getApplication<Application>()
    if (isLiveTrackingActive.value) {
      HudNavigationService.stop(ctx)
    } else if (hasLocationPerm) {
      _isSimAutoPlaying.value = false
      simLoopJob?.cancel()
      try {
        HudNavigationService.start(ctx)
      } catch (t: Throwable) {
        NavStateBus.connectIqBridge.logDiagnostic("ERR", "Live GPS start error: ${t.message}", false)
      }
    }
  }

  fun updateSettings(autoSync: Boolean = true, transform: (HudSettings) -> HudSettings) {
    settingsSyncJob?.cancel()
    settingsSyncJob =
      viewModelScope.launch {
        NavStateBus.settingsStore.updateSettings(transform)
        if (autoSync) {
          delay(140L)
          NavStateBus.pushToWatch()
        }
      }
  }

  fun setLanguage(language: AppLanguage) = updateSettings(autoSync = false) { it.copy(language = language) }
  fun setThemeMode(mode: ThemeMode) = updateSettings(autoSync = false) { it.copy(themeMode = mode) }
  fun setAutoNightEnabled(enabled: Boolean) =
    updateSettings(autoSync = true) { it.copy(autoNightEnabled = enabled) }
  fun setAutoNightTrigger(trigger: AutoNightTrigger) =
    updateSettings(autoSync = true) { it.copy(autoNightTrigger = trigger) }
  fun setHudStyle(style: HudStyle) = updateSettings { it.copy(hudStyle = style) }
  fun setColorTheme(theme: WatchColorTheme) = updateSettings { it.copy(colorTheme = theme) }
  fun setTextPreset(preset: TextPreset) = updateSettings { it.copy(textPreset = preset) }
  fun setShowVectorMap(show: Boolean) = updateSettings { it.copy(showVectorMap = show) }
  fun setMapZoomRadius(radius: Int) = updateSettings { it.copy(mapZoomRadiusMeters = radius.coerceIn(100, 300)) }
  fun setShowSpeed(show: Boolean) = updateSettings { it.copy(showSpeed = show) }
  fun setSpeedUnit(unit: SpeedUnit) = updateSettings { it.copy(speedUnit = unit) }
  fun setStripVietnameseAccents(strip: Boolean) = updateSettings { it.copy(stripVietnameseAccents = strip) }
  fun setVibrationLevel(level: VibrationLevel) = updateSettings { it.copy(vibrationLevel = level) }
  fun setAlertFar(meters: Int) = updateSettings { it.copy(alertDistanceFarMeters = meters) }
  fun setAlertNear(meters: Int) = updateSettings { it.copy(alertDistanceNearMeters = meters) }
  fun setUpdateInterval(seconds: Int) = updateSettings { it.copy(updateIntervalSeconds = seconds.coerceIn(1, 3)) }

  fun setBatteryOemConfirmed(confirmed: Boolean) {
    updateSettings(autoSync = false) { it.copy(batteryOemConfirmed = confirmed) }
    val ctx = getApplication<Application>()
    Toast.makeText(
      ctx,
      if (confirmed) "Đã lưu xác nhận chạy nền ColorOS" else "Đã bỏ xác nhận thủ công",
      Toast.LENGTH_SHORT,
    ).show()
  }

  fun syncNowToWatch() {
    NavStateBus.pushToWatch()
  }

  fun launchWatchApp() {
    NavStateBus.launchWatchApp()
  }

  fun pingWatch() {
    NavStateBus.connectIqBridge.sendPing()
  }

  fun reconnectWatch() {
    NavStateBus.connectIqBridge.reconnect()
  }

  fun clearLogs() {
    NavStateBus.connectIqBridge.clearLogs()
  }

  fun triggerContinueNextLeg() {
    NavStateBus.triggerContinueNextLeg()
  }

  fun saveCurrentTripToHistory() {
    val t = telemetry.value
    viewModelScope.launch {
      NavStateBus.tripRepository.saveTrip(
        TripHistoryEntity(
          destination = t.streetName.ifBlank { "E-Bike Ride" },
          startedAtMs = System.currentTimeMillis(),
          durationMinutes = if (t.isSimulated) 12 else 18,
          distanceKm = if (t.isSimulated) 3.2 else 4.5,
          avgSpeedKmh = t.speedKmh.coerceAtLeast(18),
          isSimulated = t.isSimulated,
        )
      )
    }
  }

  fun deleteTrip(id: Long) {
    viewModelScope.launch { NavStateBus.tripRepository.deleteTrip(id) }
  }

  fun clearTripHistory() {
    viewModelScope.launch { NavStateBus.tripRepository.clearAll() }
  }

  fun openGoogleMaps(context: Context) {
    prewarmLocation()
    if (!isLiveTrackingActive.value && _permissions.value.locationAccess) {
      _isSimAutoPlaying.value = false
      simLoopJob?.cancel()
      try {
        HudNavigationService.start(context.applicationContext)
      } catch (_: Throwable) {
      }
    }
    NavStateBus.pushToWatch(forceImmediate = true)
    try {
      val launchIntent = context.packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
      if (launchIntent != null) {
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        return
      }
      val uriIntent =
        Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=")).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      context.startActivity(uriIntent)
    } catch (_: Throwable) {
      openAppDetailsSettings(context)
    }
  }

  fun openNotificationAccessSettings(context: Context) {
    try {
      val intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      context.startActivity(intent)
    } catch (_: Throwable) {
      openAppDetailsSettings(context)
    }
  }

  fun openBatterySettings(context: Context) {
    openAppDetailsSettings(context)
  }

  fun openSystemBatteryOptimizationList(context: Context) {
    try {
      val intent =
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      context.startActivity(intent)
    } catch (_: Throwable) {
      openAppDetailsSettings(context)
    }
  }

  fun openAppDetailsSettings(context: Context) {
    try {
      val intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
          data = Uri.fromParts("package", context.packageName, null)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      context.startActivity(intent)
    } catch (_: Throwable) {
      Toast.makeText(context, "Không thể mở trang Cài đặt hệ thống", Toast.LENGTH_SHORT).show()
    }
  }

  private fun readPermissionStatus(context: Context, batteryOemConfirmed: Boolean): PermissionStatus {
    val flat =
      Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
    val cn = ComponentName(context, MapsNotificationListenerService::class.java)
    val notifOk = flat.contains(cn.flattenToString()) || flat.contains(cn.shortClassName)

    val locOk =
      ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    val btOk =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
          PackageManager.PERMISSION_GRANTED
      } else {
        true
      }

    val postNotifOk =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      } else {
        true
      }

    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val batteryOk = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false

    return PermissionStatus(
      notificationAccess = notifOk,
      locationAccess = locOk,
      bluetoothAccess = btOk,
      postNotificationsAccess = postNotifOk,
      batteryUnrestricted = batteryOk,
      batteryOemConfirmed = batteryOemConfirmed,
    )
  }
}
