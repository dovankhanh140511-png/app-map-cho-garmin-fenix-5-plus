package com.example.service

import android.app.PendingIntent
import android.content.Context
import com.example.data.garmin.ConnectIqBridge
import com.example.data.local.AppDatabase
import com.example.data.local.SettingsDataStore
import com.example.data.local.TripHistoryRepository
import com.example.data.network.OverpassEngine
import com.example.data.network.SimulatedRoadGenerator
import com.example.data.network.VectorMapProjector
import com.example.domain.model.HudSettings
import com.example.domain.model.HudStyle
import com.example.domain.model.ManeuverType
import com.example.domain.model.NavTelemetry
import com.example.domain.model.NightModeStatus
import com.example.domain.model.SimScenario
import com.example.domain.util.NightModeEvaluator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Process-level coordinator connecting MapsNotificationListenerService, HudNavigationService,
 * ConnectIqBridge, and the Jetpack Compose UI.
 */
object NavStateBus {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  @Volatile private var initialized = false
  lateinit var settingsStore: SettingsDataStore
    private set
  lateinit var tripRepository: TripHistoryRepository
    private set
  lateinit var connectIqBridge: ConnectIqBridge
    private set
  val overpassEngine = OverpassEngine()

  private val _settings = MutableStateFlow(HudSettings())
  val settings: StateFlow<HudSettings> = _settings.asStateFlow()

  private val _telemetry = MutableStateFlow(createInitialSimTelemetry(SimScenario.URBAN_RIGHT, HudSettings()))
  val telemetry: StateFlow<NavTelemetry> = _telemetry.asStateFlow()

  private val _isLiveTrackingActive = MutableStateFlow(false)
  val isLiveTrackingActive: StateFlow<Boolean> = _isLiveTrackingActive.asStateFlow()

  private val _nightModeStatus =
    MutableStateFlow(
      NightModeEvaluator.evaluate(_settings.value, _telemetry.value.latitude, _telemetry.value.longitude)
    )
  val nightModeStatus: StateFlow<NightModeStatus> = _nightModeStatus.asStateFlow()

  @Volatile private var lastTrackedBearing: Float? = null
  @Volatile var pendingContinueIntent: PendingIntent? = null

  private fun signedAngleDelta(fromDeg: Float, toDeg: Float): Float {
    var diff = (toDeg - fromDeg) % 360f
    if (diff > 180f) diff -= 360f
    if (diff < -180f) diff += 360f
    return diff
  }

  fun ensureInitialized(context: Context) {
    if (initialized) return
    synchronized(this) {
      if (initialized) return
      val appCtx = context.applicationContext
      settingsStore = SettingsDataStore(appCtx)
      tripRepository = TripHistoryRepository(AppDatabase.getInstance(appCtx).tripHistoryDao())
      connectIqBridge = ConnectIqBridge(appCtx).apply {
        onWatchCommand = { cmd -> handleWatchCommand(cmd) }
        onWatchConnected = { pushToWatch(forceImmediate = true) }
      }
      scope.launch(Dispatchers.IO) {
        overpassEngine.initCache(appCtx.filesDir)
      }
      scope.launch {
        connectIqBridge.initialize()
      }
      scope.launch {
        settingsStore.settingsFlow.collect { loaded ->
          _settings.value = loaded
          refreshNightMode(forcePushIfChanged = false)
          val current = _telemetry.value
          if (current.isSimulated && current.activeScenario != null) {
            applySimulatedScenario(
              current.activeScenario,
              loaded,
              current.distanceToTurnMeters,
              current.bearingDeg,
              current.speedKmh,
            )
          }
        }
      }
      initialized = true
    }
  }

  fun refreshNightMode(forcePushIfChanged: Boolean = true) {
    val curSettings = _settings.value
    val curTel = _telemetry.value
    val prevNight = _nightModeStatus.value.isNightActive
    val nextStatus = NightModeEvaluator.evaluate(curSettings, curTel.latitude, curTel.longitude)
    _nightModeStatus.value = nextStatus
    if (prevNight != nextStatus.isNightActive) {
      connectIqBridge.logDiagnostic(
        "SYS",
        if (nextStatus.isNightActive) "Auto Night MIP ON (${nextStatus.sunsetLabel}–${nextStatus.sunriseLabel})"
        else "Daylight MIP restored (${nextStatus.sunriseLabel})",
        true,
      )
      if (forcePushIfChanged) {
        pushToWatch(forceImmediate = true)
      }
    }
  }

  fun updateMapsNotificationData(
    maneuver: ManeuverType,
    distanceMeters: Int,
    distanceText: String,
    streetName: String,
    remainingDistanceText: String,
    etaText: String,
    continueIntent: PendingIntent?,
  ) {
    pendingContinueIntent = continueIntent
    val currentSettings = _settings.value
    val mapEnabled = currentSettings.showVectorMap && currentSettings.hudStyle != HudStyle.MINIMAL_HUD
    val snapshot = _telemetry.value

    // Hydrate from disk cache if RAM snapshot is still empty
    var roadsSnapshot = if (mapEnabled) overpassEngine.getCachedRoadsSnapshot() else emptyList()
    if (mapEnabled && roadsSnapshot.isEmpty()) {
      roadsSnapshot = overpassEngine.tryHydrateFromDisk(snapshot.latitude, snapshot.longitude).orEmpty()
    }

    _telemetry.update { cur ->
      val updatedRoads =
        if (mapEnabled) {
          VectorMapProjector.projectRoadsHeadingUp(
            roads = roadsSnapshot,
            centerLat = cur.latitude,
            centerLon = cur.longitude,
            bearingDeg = cur.bearingDeg,
            radiusMeters = currentSettings.mapZoomRadiusMeters,
            maneuver = maneuver,
            distanceToTurnMeters = distanceMeters,
            targetStreetName = streetName,
            includeFallbackGuidance = true,
          )
        } else {
          emptyList()
        }
      cur.copy(
        maneuver = maneuver,
        distanceToTurnMeters = distanceMeters,
        distanceText = distanceText,
        streetName = streetName,
        remainingDistanceText = remainingDistanceText,
        etaText = etaText,
        isSimulated = false,
        activeScenario = null,
        hasNextLegPrompt = continueIntent != null,
        vectorRoads = updatedRoads,
        timestampMs = System.currentTimeMillis(),
      )
    }
    pushToWatch(forceImmediate = true)

    if (mapEnabled && overpassEngine.needsRefresh(_telemetry.value.latitude, _telemetry.value.longitude)) {
      scope.launch(Dispatchers.IO) {
        val latest = _telemetry.value
        val fetched =
          overpassEngine.getRoadsNear(latest.latitude, latest.longitude, fetchRadiusMeters = 450).getOrNull()
        if (fetched != null && fetched.isNotEmpty()) {
          val curTel = _telemetry.value
          val freshProjected =
            VectorMapProjector.projectRoadsHeadingUp(
              roads = fetched,
              centerLat = curTel.latitude,
              centerLon = curTel.longitude,
              bearingDeg = curTel.bearingDeg,
              radiusMeters = currentSettings.mapZoomRadiusMeters,
              maneuver = curTel.maneuver,
              distanceToTurnMeters = curTel.distanceToTurnMeters,
              targetStreetName = curTel.streetName,
              includeFallbackGuidance = true,
            )
          _telemetry.update { it.copy(vectorRoads = freshProjected, timestampMs = System.currentTimeMillis()) }
          pushToWatch(forceImmediate = true)
        }
      }
    }
  }

  fun prewarmLocation(lat: Double, lon: Double) {
    val cur = _telemetry.value
    if (cur.isSimulated && cur.latitude == 10.7745 && cur.longitude == 106.7034) {
      _telemetry.update { it.copy(latitude = lat, longitude = lon) }
    }
    refreshNightMode(forcePushIfChanged = false)
    val currentSettings = _settings.value
    if (!currentSettings.showVectorMap) return
    scope.launch(Dispatchers.IO) {
      val diskHit = overpassEngine.tryHydrateFromDisk(lat, lon)
      if (diskHit != null && diskHit.isNotEmpty()) {
        connectIqBridge.logDiagnostic("MAP", "Disk cache ready (${diskHit.size} roads)", true)
      }
      if (overpassEngine.needsRefresh(lat, lon)) {
        val fetched = overpassEngine.getRoadsNear(lat, lon, fetchRadiusMeters = 450).getOrNull()
        if (fetched != null && fetched.isNotEmpty()) {
          connectIqBridge.logDiagnostic("MAP", "Prewarmed ${fetched.size} OSM roads", true)
        }
      }
    }
  }

  fun updateGpsAndRoads(
    lat: Double,
    lon: Double,
    speedKmh: Int,
    bearingDeg: Float,
  ) {
    scope.launch(Dispatchers.Default) {
      val currentSettings = _settings.value
      val mapEnabled = currentSettings.showVectorMap && currentSettings.hudStyle != HudStyle.MINIMAL_HUD
      val radius = currentSettings.mapZoomRadiusMeters
      val snapshotTelemetry = _telemetry.value

      // 1. Immediately check RAM cache -> Disk cache -> instant projection (< 5ms, 0 network lag)
      var cachedRoads = if (mapEnabled) overpassEngine.getCachedRoadsSnapshot() else emptyList()
      if (mapEnabled && cachedRoads.isEmpty()) {
        cachedRoads = overpassEngine.tryHydrateFromDisk(lat, lon).orEmpty()
      }

      val immediateProjected =
        if (mapEnabled) {
          VectorMapProjector.projectRoadsHeadingUp(
            roads = cachedRoads,
            centerLat = lat,
            centerLon = lon,
            bearingDeg = bearingDeg,
            radiusMeters = radius,
            maneuver = snapshotTelemetry.maneuver,
            distanceToTurnMeters = snapshotTelemetry.distanceToTurnMeters,
            targetStreetName = snapshotTelemetry.streetName,
            includeFallbackGuidance = true,
          )
        } else {
          emptyList()
        }

      val prevBearing = lastTrackedBearing
      val deltaBearing = if (prevBearing != null) abs(signedAngleDelta(prevBearing, bearingDeg)) else 0f
      val yaw =
        if (prevBearing != null) (signedAngleDelta(prevBearing, bearingDeg) * 1.4f).coerceIn(-45f, 45f)
        else 0f
      lastTrackedBearing = bearingDeg

      _telemetry.update { cur ->
        cur.copy(
          latitude = lat,
          longitude = lon,
          speedKmh = speedKmh,
          bearingDeg = bearingDeg,
          headingDeltaDeg = yaw,
          isSimulated = false,
          activeScenario = null,
          vectorRoads = immediateProjected,
          timestampMs = System.currentTimeMillis(),
        )
      }
      refreshNightMode(forcePushIfChanged = false)
      pushToWatch(forceImmediate = deltaBearing >= 8f)

      // 2. Refresh Overpass roads asynchronously in background if cache stale
      if (mapEnabled && overpassEngine.needsRefresh(lat, lon)) {
        val fetched = overpassEngine.getRoadsNear(lat, lon, fetchRadiusMeters = 450).getOrNull()
        if (fetched != null && fetched.isNotEmpty()) {
          val latest = _telemetry.value
          val freshProjected =
            VectorMapProjector.projectRoadsHeadingUp(
              roads = fetched,
              centerLat = latest.latitude,
              centerLon = latest.longitude,
              bearingDeg = latest.bearingDeg,
              radiusMeters = _settings.value.mapZoomRadiusMeters,
              maneuver = latest.maneuver,
              distanceToTurnMeters = latest.distanceToTurnMeters,
              targetStreetName = latest.streetName,
              includeFallbackGuidance = true,
            )
          _telemetry.update { cur ->
            cur.copy(vectorRoads = freshProjected, timestampMs = System.currentTimeMillis())
          }
          pushToWatch(forceImmediate = true)
        }
      }
    }
  }

  private fun abs(v: Float): Float = if (v < 0f) -v else v

  fun setLiveTrackingActive(active: Boolean) {
    _isLiveTrackingActive.value = active
  }

  fun selectSimScenario(scenario: SimScenario) {
    val s = _settings.value
    val next = createInitialSimTelemetry(scenario, s)
    _telemetry.value = next
    pushToWatch(forceImmediate = true)
  }

  fun stepSimulationTick() {
    val cur = _telemetry.value
    val scenario = cur.activeScenario ?: return
    val s = _settings.value
    val nextDist =
      when (scenario) {
        SimScenario.ARRIVED -> 0
        else -> {
          val dec = (cur.speedKmh * 1000 / 3600).coerceAtLeast(5)
          val candidate = cur.distanceToTurnMeters - dec
          if (candidate <= 10) {
            SimulatedRoadGenerator.scenarioBaseTelemetry(scenario, s.mapZoomRadiusMeters).second
          } else {
            candidate
          }
        }
      }
    val nextBearing =
      when (scenario) {
        SimScenario.ROUNDABOUT -> (cur.bearingDeg + 8f) % 360f
        SimScenario.URBAN_RIGHT -> ((45 - nextDist).coerceIn(0, 35) / 35f) * 42f
        else -> 0f
      }
    applySimulatedScenario(scenario, s, nextDist, nextBearing, cur.speedKmh)
    pushToWatch()
  }

  fun pushToWatch(forceImmediate: Boolean = false) {
    if (!initialized) return
    val effectiveSettings = NightModeEvaluator.effectiveSettings(_settings.value, _nightModeStatus.value)
    connectIqBridge.sendTelemetryPacket(_telemetry.value, effectiveSettings, forceImmediate)
  }

  fun launchWatchApp() {
    if (!initialized) return
    connectIqBridge.launchWatchApp()
  }

  fun refreshWatchConnection() {
    if (!initialized) return
    connectIqBridge.ensureReadyAndRefresh()
  }

  fun triggerContinueNextLeg(): Boolean {
    val intent = pendingContinueIntent ?: return false
    return try {
      intent.send()
      pendingContinueIntent = null
      _telemetry.update { it.copy(hasNextLegPrompt = false) }
      true
    } catch (_: Throwable) {
      false
    }
  }

  private fun handleWatchCommand(cmd: String) {
    when (cmd) {
      "next_leg" -> triggerContinueNextLeg()
      "cycle_zoom" -> {
        scope.launch {
          settingsStore.updateSettings { cur ->
            val nextRadius =
              when {
                cur.mapZoomRadiusMeters < 150 -> 150
                cur.mapZoomRadiusMeters < 200 -> 200
                cur.mapZoomRadiusMeters < 250 -> 250
                cur.mapZoomRadiusMeters < 300 -> 300
                else -> 100
              }
            cur.copy(mapZoomRadiusMeters = nextRadius)
          }
          pushToWatch(forceImmediate = true)
        }
      }
      "cycle_hud" -> {
        scope.launch {
          settingsStore.updateSettings { cur ->
            val nextStyle = HudStyle.fromId((cur.hudStyle.id + 1) % HudStyle.entries.size)
            cur.copy(hudStyle = nextStyle)
          }
          pushToWatch(forceImmediate = true)
        }
      }
    }
  }

  private fun applySimulatedScenario(
    scenario: SimScenario,
    settings: HudSettings,
    distanceMeters: Int,
    bearingDeg: Float,
    speedKmh: Int,
  ) {
    val baseLat = 10.7745
    val baseLon = 106.7034
    val roads = SimulatedRoadGenerator.buildScenarioRoads(scenario, baseLat, baseLon, distanceMeters)
    val projected =
      VectorMapProjector.projectRoadsHeadingUp(
        roads = roads,
        centerLat = baseLat,
        centerLon = baseLon,
        bearingDeg = bearingDeg,
        radiusMeters = settings.mapZoomRadiusMeters,
      )
    val (maneuver, _) = SimulatedRoadGenerator.scenarioBaseTelemetry(scenario, settings.mapZoomRadiusMeters)
    val street =
      when (scenario) {
        SimScenario.URBAN_RIGHT -> "Lê Lợi → Nguyễn Huệ"
        SimScenario.HIGHWAY_STRAIGHT -> "Đại lộ Võ Văn Kiệt"
        SimScenario.ROUNDABOUT -> "Vòng xoay Quách Thị Trang"
        SimScenario.ARRIVED -> "Bến Thành (Đích đến)"
      }
    val distTxt =
      if (distanceMeters >= 1000) String.format("%.1f km", distanceMeters / 1000.0)
      else "$distanceMeters m"

    val simDelta =
      when (scenario) {
        SimScenario.ROUNDABOUT -> 16f
        SimScenario.URBAN_RIGHT -> if (bearingDeg > 1f) 18f else 0f
        else -> 0f
      }
    _telemetry.update {
      it.copy(
        maneuver = maneuver,
        distanceToTurnMeters = distanceMeters,
        distanceText = distTxt,
        streetName = street,
        remainingDistanceText =
          when (scenario) {
            SimScenario.URBAN_RIGHT -> "2.8 km"
            SimScenario.HIGHWAY_STRAIGHT -> "6.5 km"
            SimScenario.ROUNDABOUT -> "1.4 km"
            SimScenario.ARRIVED -> "0 m"
          },
        etaText = if (scenario == SimScenario.ARRIVED) "Đã đến" else "17:45",
        progressFraction =
          when (scenario) {
            SimScenario.ARRIVED -> 1.0f
            else -> {
              val base = SimulatedRoadGenerator.scenarioBaseTelemetry(scenario, settings.mapZoomRadiusMeters).second.toFloat().coerceAtLeast(1f)
              (0.25f + (1f - (distanceMeters / base).coerceIn(0f, 1f)) * 0.72f).coerceIn(0.25f, 0.98f)
            }
          },
        speedKmh = speedKmh,
        bearingDeg = bearingDeg,
        headingDeltaDeg = simDelta,
        isSimulated = true,
        activeScenario = scenario,
        vectorRoads = projected,
        timestampMs = System.currentTimeMillis(),
      )
    }
  }

  private fun createInitialSimTelemetry(scenario: SimScenario, settings: HudSettings): NavTelemetry {
    val baseLat = 10.7745
    val baseLon = 106.7034
    val (maneuver, dist) = SimulatedRoadGenerator.scenarioBaseTelemetry(scenario, settings.mapZoomRadiusMeters)
    val speed =
      when (scenario) {
        SimScenario.URBAN_RIGHT -> 24
        SimScenario.HIGHWAY_STRAIGHT -> 42
        SimScenario.ROUNDABOUT -> 18
        SimScenario.ARRIVED -> 0
      }
    val bearing = if (scenario == SimScenario.ROUNDABOUT) 18f else 0f
    val roads = SimulatedRoadGenerator.buildScenarioRoads(scenario, baseLat, baseLon, dist)
    val projected =
      VectorMapProjector.projectRoadsHeadingUp(
        roads = roads,
        centerLat = baseLat,
        centerLon = baseLon,
        bearingDeg = bearing,
        radiusMeters = settings.mapZoomRadiusMeters,
      )
    return NavTelemetry(
      maneuver = maneuver,
      distanceToTurnMeters = dist,
      distanceText = if (dist >= 1000) String.format("%.1f km", dist / 1000.0) else "$dist m",
      streetName =
        when (scenario) {
          SimScenario.URBAN_RIGHT -> "Lê Lợi → Nguyễn Huệ"
          SimScenario.HIGHWAY_STRAIGHT -> "Đại lộ Võ Văn Kiệt"
          SimScenario.ROUNDABOUT -> "Vòng xoay Quách Thị Trang"
          SimScenario.ARRIVED -> "Bến Thành (Đích đến)"
        },
      remainingDistanceText =
        when (scenario) {
          SimScenario.URBAN_RIGHT -> "2.8 km"
          SimScenario.HIGHWAY_STRAIGHT -> "6.5 km"
          SimScenario.ROUNDABOUT -> "1.4 km"
          SimScenario.ARRIVED -> "0 m"
        },
      etaText = if (scenario == SimScenario.ARRIVED) "Đã đến" else "17:45",
      progressFraction =
        when (scenario) {
          SimScenario.URBAN_RIGHT -> 0.45f
          SimScenario.HIGHWAY_STRAIGHT -> 0.28f
          SimScenario.ROUNDABOUT -> 0.74f
          SimScenario.ARRIVED -> 1.0f
        },
      speedKmh = speed,
      bearingDeg = bearing,
      latitude = baseLat,
      longitude = baseLon,
      isSimulated = true,
      activeScenario = scenario,
      hasNextLegPrompt = scenario == SimScenario.ARRIVED,
      vectorRoads = projected,
    )
  }
}
