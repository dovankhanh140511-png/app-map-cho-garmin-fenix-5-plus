package com.example.domain.model

enum class AppLanguage(val code: String) {
  VI("vi"),
  EN("en"),
}

enum class ThemeMode {
  SYSTEM,
  DARK,
  LIGHT,
}

enum class HudStyle(val id: Int) {
  MAP_AND_HUD(0),
  MAP_FOCUS(1),
  MINIMAL_HUD(2),
  HANDLEBAR_90(3);

  companion object {
    fun fromId(id: Int): HudStyle = entries.firstOrNull { it.id == id } ?: MAP_AND_HUD
  }
}

enum class WatchColorTheme(val id: Int) {
  HIGH_CONTRAST_DARK(0),
  DAYLIGHT_WHITE(1),
  TACTICAL_GREEN(2);

  companion object {
    fun fromId(id: Int): WatchColorTheme = entries.firstOrNull { it.id == id } ?: HIGH_CONTRAST_DARK
  }
}

enum class TextPreset(val id: Int) {
  BALANCED(0),
  STREET_PRIORITY(1),
  DISTANCE_PRIORITY(2),
  EXTRA_LARGE(3);

  companion object {
    fun fromId(id: Int): TextPreset = entries.firstOrNull { it.id == id } ?: BALANCED
  }
}

enum class SpeedUnit(val id: Int) {
  KMH(0),
  MPH(1);

  companion object {
    fun fromId(id: Int): SpeedUnit = entries.firstOrNull { it.id == id } ?: KMH
  }
}

enum class VibrationLevel(val id: Int) {
  OFF(0),
  LIGHT(1),
  STRONG(2);

  companion object {
    fun fromId(id: Int): VibrationLevel = entries.firstOrNull { it.id == id } ?: STRONG
  }
}

enum class ManeuverType(val code: Int) {
  STRAIGHT(0),
  RIGHT(1),
  LEFT(2),
  SLIGHT_RIGHT(3),
  SLIGHT_LEFT(4),
  U_TURN(5),
  ROUNDABOUT(6),
  DESTINATION(7);

  companion object {
    fun fromCode(code: Int): ManeuverType = entries.firstOrNull { it.code == code } ?: STRAIGHT
  }
}

enum class SimScenario(val id: String) {
  URBAN_RIGHT("urban_right"),
  HIGHWAY_STRAIGHT("highway_straight"),
  ROUNDABOUT("roundabout"),
  ARRIVED("arrived"),
}

enum class ConnectionStatus {
  READY_SIMULATED,
  SEARCHING,
  CONNECTED,
  GCM_NOT_INSTALLED,
  ERROR,
}

data class HudSettings(
  val language: AppLanguage = AppLanguage.VI,
  val themeMode: ThemeMode = ThemeMode.SYSTEM,
  val hudStyle: HudStyle = HudStyle.MAP_AND_HUD,
  val colorTheme: WatchColorTheme = WatchColorTheme.HIGH_CONTRAST_DARK,
  val textPreset: TextPreset = TextPreset.BALANCED,
  val showVectorMap: Boolean = true,
  val mapZoomRadiusMeters: Int = 200,
  val showSpeed: Boolean = true,
  val speedUnit: SpeedUnit = SpeedUnit.KMH,
  val stripVietnameseAccents: Boolean = true,
  val vibrationLevel: VibrationLevel = VibrationLevel.STRONG,
  val alertDistanceFarMeters: Int = 100,
  val alertDistanceNearMeters: Int = 30,
  val updateIntervalSeconds: Int = 1,
  val batteryOemConfirmed: Boolean = false,
)

data class VectorSegment(
  val x1: Int,
  val y1: Int,
  val x2: Int,
  val y2: Int,
  val isPrimary: Boolean = false,
)

data class NavTelemetry(
  val maneuver: ManeuverType = ManeuverType.RIGHT,
  val distanceToTurnMeters: Int = 140,
  val distanceText: String = "140 m",
  val streetName: String = "Nguyen Hue",
  val remainingDistanceText: String = "3.4 km",
  val etaText: String = "17:42",
  val progressFraction: Float = 0.42f,
  val speedKmh: Int = 24,
  val bearingDeg: Float = 28f,
  val headingDeltaDeg: Float = 0f,
  val latitude: Double = 10.7745,
  val longitude: Double = 106.7034,
  val isSimulated: Boolean = true,
  val activeScenario: SimScenario? = SimScenario.URBAN_RIGHT,
  val hasNextLegPrompt: Boolean = false,
  val vectorRoads: List<VectorSegment> = emptyList(),
  val timestampMs: Long = System.currentTimeMillis(),
)

data class PacketLogEntry(
  val id: Long,
  val timestamp: String,
  val direction: String,
  val summary: String,
  val byteSize: Int,
  val speedKmh: Int,
  val segmentCount: Int,
  val success: Boolean,
)

data class PermissionStatus(
  val notificationAccess: Boolean = false,
  val locationAccess: Boolean = false,
  val bluetoothAccess: Boolean = true,
  val postNotificationsAccess: Boolean = true,
  val batteryUnrestricted: Boolean = false,
  val batteryOemConfirmed: Boolean = false,
)

data class WatchStatus(
  val deviceName: String = "Garmin fēnix 5 Plus",
  val connectionStatus: ConnectionStatus = ConnectionStatus.READY_SIMULATED,
  val packetsSent: Int = 0,
  val lastHeartbeatText: String = "--:--:--",
  val lastAckSummary: String = "Preview Ready",
  val watchAppInstalled: Boolean? = null,
)
