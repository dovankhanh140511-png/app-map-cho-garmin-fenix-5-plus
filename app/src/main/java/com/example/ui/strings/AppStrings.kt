package com.example.ui.strings

import com.example.domain.model.AppLanguage
import com.example.domain.model.AutoNightTrigger
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.HudStyle
import com.example.domain.model.ManeuverType
import com.example.domain.model.SimScenario
import com.example.domain.model.TextPreset
import com.example.domain.model.ThemeMode
import com.example.domain.model.VibrationLevel
import com.example.domain.model.WatchColorTheme

data class UiStrings(
  val tabDashboard: String,
  val tabStudio: String,
  val tabSettings: String,
  val tabLogs: String,
  val dashboardTitle: String,
  val dashboardSubtitle: String,
  val watchCardTitle: String,
  val packetsSentLabel: String,
  val heartbeatLabel: String,
  val openGoogleMaps: String,
  val simSectionTitle: String,
  val simAutoPlayStart: String,
  val simAutoPlayStop: String,
  val gpsLiveStart: String,
  val gpsLiveStop: String,
  val continueNextLeg: String,
  val telemetryCardTitle: String,
  val streetLabel: String,
  val remainingLabel: String,
  val etaLabel: String,
  val speedLabel: String,
  val historyTitle: String,
  val historySaveCurrent: String,
  val historyClear: String,
  val historyEmpty: String,
  val studioTitle: String,
  val studioSubtitle: String,
  val studioScenarioChipTitle: String,
  val hudStyleTitle: String,
  val colorThemeTitle: String,
  val textPresetTitle: String,
  val syncNowButton: String,
  val syncedToast: String,
  val settingsTitle: String,
  val settingsAppearanceSection: String,
  val languageLabel: String,
  val themeModeLabel: String,
  val autoNightTitle: String,
  val autoNightDesc: String,
  val autoNightTriggerLabel: String,
  val autoNightActiveBadge: String,
  val autoNightDayBadge: String,
  val nightMipStudioBadge: String,
  val mapSpeedSection: String,
  val showVectorMapLabel: String,
  val showVectorMapDesc: String,
  val zoomRadiusLabel: String,
  val showSpeedLabel: String,
  val speedUnitLabel: String,
  val stripAccentsLabel: String,
  val stripAccentsDesc: String,
  val alertsPowerSection: String,
  val vibrationLevelLabel: String,
  val alertFarLabel: String,
  val alertNearLabel: String,
  val updateRateLabel: String,
  val updateRateStationaryNote: String,
  val permissionsSection: String,
  val permNotificationTitle: String,
  val permNotificationHint: String,
  val permLocationTitle: String,
  val permBluetoothTitle: String,
  val permPostNotifTitle: String,
  val permBatteryTitle: String,
  val permBatteryHint: String,
  val permBatteryConfirmOem: String,
  val permBatterySystemList: String,
  val permGranted: String,
  val permGrantedOem: String,
  val permMissing: String,
  val permConfigure: String,
  val openWatchApp: String,
  val missingPermsBanner: String,
  val logsTitle: String,
  val logsSubtitle: String,
  val pingWatch: String,
  val reconnectWatch: String,
  val clearLogs: String,
  val logsEmpty: String,
)

object AppStringsProvider {
  fun forLanguage(lang: AppLanguage): UiStrings =
    if (lang == AppLanguage.VI) VietnameseStrings else EnglishStrings

  fun connectionLabel(status: ConnectionStatus, lang: AppLanguage): String =
    if (lang == AppLanguage.VI) {
      when (status) {
        ConnectionStatus.CONNECTED -> "Đã kết nối BLE"
        ConnectionStatus.SEARCHING -> "Đang tìm đồng hồ..."
        ConnectionStatus.GCM_NOT_INSTALLED -> "Chế độ Studio (Chưa có Garmin Connect)"
        ConnectionStatus.READY_SIMULATED -> "Sẵn sàng (Xem trước trực tiếp)"
        ConnectionStatus.ERROR -> "Lỗi kết nối"
      }
    } else {
      when (status) {
        ConnectionStatus.CONNECTED -> "BLE Connected"
        ConnectionStatus.SEARCHING -> "Searching watch..."
        ConnectionStatus.GCM_NOT_INSTALLED -> "Studio Mode (No Garmin Connect)"
        ConnectionStatus.READY_SIMULATED -> "Ready (Live Preview)"
        ConnectionStatus.ERROR -> "Connection Error"
      }
    }

  fun scenarioLabel(scenario: SimScenario, lang: AppLanguage): String =
    if (lang == AppLanguage.VI) {
      when (scenario) {
        SimScenario.URBAN_RIGHT -> "Nội đô Rẽ phải"
        SimScenario.HIGHWAY_STRAIGHT -> "Đường thẳng tốc độ cao"
        SimScenario.ROUNDABOUT -> "Vòng xuyến"
        SimScenario.ARRIVED -> "Đã đến nơi"
      }
    } else {
      when (scenario) {
        SimScenario.URBAN_RIGHT -> "Urban Right Turn"
        SimScenario.HIGHWAY_STRAIGHT -> "Fast Straight"
        SimScenario.ROUNDABOUT -> "Roundabout"
        SimScenario.ARRIVED -> "Arrived"
      }
    }

  fun hudStyleLabel(style: HudStyle, lang: AppLanguage): String =
    if (lang == AppLanguage.VI) {
      when (style) {
        HudStyle.MAP_AND_HUD -> "Bản đồ + HUD cân bằng"
        HudStyle.MAP_FOCUS -> "Ưu tiên bản đồ rộng"
        HudStyle.MINIMAL_HUD -> "HUD tối giản cỡ lớn"
        HudStyle.HANDLEBAR_90 -> "Gắn ghi-đông xoay 90°"
      }
    } else {
      when (style) {
        HudStyle.MAP_AND_HUD -> "Map + Balanced HUD"
        HudStyle.MAP_FOCUS -> "Map Focus Wide"
        HudStyle.MINIMAL_HUD -> "Minimal Large HUD"
        HudStyle.HANDLEBAR_90 -> "Handlebar 90° Rotate"
      }
    }

  fun colorThemeLabel(theme: WatchColorTheme, lang: AppLanguage): String =
    if (lang == AppLanguage.VI) {
      when (theme) {
        WatchColorTheme.HIGH_CONTRAST_DARK -> "Nền đen tương phản"
        WatchColorTheme.DAYLIGHT_WHITE -> "Nền trắng ngoài nắng"
        WatchColorTheme.TACTICAL_GREEN -> "Xanh Tactical"
        WatchColorTheme.NIGHT_ULTRA_MIP -> "Đêm MIP tiết kiệm"
      }
    } else {
      when (theme) {
        WatchColorTheme.HIGH_CONTRAST_DARK -> "High-Contrast Dark"
        WatchColorTheme.DAYLIGHT_WHITE -> "Daylight White"
        WatchColorTheme.TACTICAL_GREEN -> "Tactical Green"
        WatchColorTheme.NIGHT_ULTRA_MIP -> "Night Ultra MIP"
      }
    }

  fun nightTriggerLabel(trigger: AutoNightTrigger, lang: AppLanguage): String =
    if (lang == AppLanguage.VI) {
      when (trigger) {
        AutoNightTrigger.SOLAR_GPS -> "Hoàng hôn GPS (dự phòng 18h–06h)"
        AutoNightTrigger.SCHEDULE_18_06 -> "Cố định 18:00 – 06:00"
      }
    } else {
      when (trigger) {
        AutoNightTrigger.SOLAR_GPS -> "GPS Sunset (18:00–06:00 fallback)"
        AutoNightTrigger.SCHEDULE_18_06 -> "Fixed 18:00 – 06:00"
      }
    }

  fun textPresetLabel(preset: TextPreset, lang: AppLanguage): String =
    if (lang == AppLanguage.VI) {
      when (preset) {
        TextPreset.BALANCED -> "Cân bằng"
        TextPreset.STREET_PRIORITY -> "Ưu tiên tên đường"
        TextPreset.DISTANCE_PRIORITY -> "Ưu tiên khoảng cách"
        TextPreset.EXTRA_LARGE -> "Chữ lớn toàn diện"
      }
    } else {
      when (preset) {
        TextPreset.BALANCED -> "Balanced"
        TextPreset.STREET_PRIORITY -> "Street Priority"
        TextPreset.DISTANCE_PRIORITY -> "Distance Priority"
        TextPreset.EXTRA_LARGE -> "Extra Large"
      }
    }

  fun vibrationLabel(level: VibrationLevel, lang: AppLanguage): String =
    if (lang == AppLanguage.VI) {
      when (level) {
        VibrationLevel.OFF -> "Tắt"
        VibrationLevel.LIGHT -> "Nhẹ"
        VibrationLevel.STRONG -> "Mạnh"
      }
    } else {
      when (level) {
        VibrationLevel.OFF -> "Off"
        VibrationLevel.LIGHT -> "Light"
        VibrationLevel.STRONG -> "Strong"
      }
    }

  fun themeModeLabel(mode: ThemeMode, lang: AppLanguage): String =
    if (lang == AppLanguage.VI) {
      when (mode) {
        ThemeMode.SYSTEM -> "Hệ thống"
        ThemeMode.DARK -> "Tối"
        ThemeMode.LIGHT -> "Sáng"
      }
    } else {
      when (mode) {
        ThemeMode.SYSTEM -> "System"
        ThemeMode.DARK -> "Dark"
        ThemeMode.LIGHT -> "Light"
      }
    }

  fun maneuverText(m: ManeuverType, lang: AppLanguage): String =
    if (lang == AppLanguage.VI) {
      when (m) {
        ManeuverType.STRAIGHT -> "Đi thẳng"
        ManeuverType.RIGHT -> "Rẽ phải"
        ManeuverType.LEFT -> "Rẽ trái"
        ManeuverType.SLIGHT_RIGHT -> "Chếch phải"
        ManeuverType.SLIGHT_LEFT -> "Chếch trái"
        ManeuverType.U_TURN -> "Quay đầu"
        ManeuverType.ROUNDABOUT -> "Vào vòng xuyến"
        ManeuverType.DESTINATION -> "Đã đến đích"
      }
    } else {
      when (m) {
        ManeuverType.STRAIGHT -> "Go Straight"
        ManeuverType.RIGHT -> "Turn Right"
        ManeuverType.LEFT -> "Turn Left"
        ManeuverType.SLIGHT_RIGHT -> "Slight Right"
        ManeuverType.SLIGHT_LEFT -> "Slight Left"
        ManeuverType.U_TURN -> "U-Turn"
        ManeuverType.ROUNDABOUT -> "Roundabout"
        ManeuverType.DESTINATION -> "Arrived"
      }
    }

  private val VietnameseStrings =
    UiStrings(
      tabDashboard = "Điều hướng",
      tabStudio = "Watch Studio",
      tabSettings = "Hệ thống",
      tabLogs = "Nhật ký",
      dashboardTitle = "fēnix HUD",
      dashboardSubtitle = "Máy chủ dẫn đường xe đạp điện",
      watchCardTitle = "Garmin fēnix 5 Plus",
      packetsSentLabel = "Gói tin đã gửi",
      heartbeatLabel = "Nhịp đồng bộ",
      openGoogleMaps = "Mở Google Maps",
      simSectionTitle = "Chạy thử lộ trình giả lập",
      simAutoPlayStart = "Chạy tự động",
      simAutoPlayStop = "Tạm dừng",
      gpsLiveStart = "Bật GPS thực",
      gpsLiveStop = "Tắt GPS thực",
      continueNextLeg = "Tiếp tục chặng kế tiếp",
      telemetryCardTitle = "Dữ liệu đang phát",
      streetLabel = "Đoạn đường",
      remainingLabel = "Còn lại",
      etaLabel = "Giờ đến",
      speedLabel = "Tốc độ",
      historyTitle = "Lịch sử chuyến đi",
      historySaveCurrent = "Lưu chuyến hiện tại",
      historyClear = "Xóa tất cả",
      historyEmpty = "Chưa có chuyến đi nào được lưu cục bộ.",
      studioTitle = "Watch Studio 240×240",
      studioSubtitle = "Xem trước trực tiếp trên mặt đồng hồ fēnix 5 Plus",
      studioScenarioChipTitle = "Kịch bản thử nhanh",
      hudStyleTitle = "Kiểu giao diện HUD",
      colorThemeTitle = "Bảng màu hiển thị MIP",
      textPresetTitle = "Cỡ chữ & Tỷ lệ",
      syncNowButton = "Đồng bộ ngay sang đồng hồ",
      syncedToast = "Đã đẩy cấu hình sang Garmin fēnix 5 Plus",
      settingsTitle = "Hệ thống & Thông số",
      settingsAppearanceSection = "Giao diện & Ngôn ngữ",
      languageLabel = "Ngôn ngữ hiển thị",
      themeModeLabel = "Chế độ Sáng / Tối",
      autoNightTitle = "Tự động Chế độ Đêm MIP (Đồng hồ + App)",
      autoNightDesc = "Chuyển nền đen sâu, giữ tuyến đường sáng rõ để tiết kiệm pin tối đa khi đi đêm",
      autoNightTriggerLabel = "Điều kiện tự động chuyển tối",
      autoNightActiveBadge = "Đang bật Đêm MIP",
      autoNightDayBadge = "Chế độ Ban ngày",
      nightMipStudioBadge = "Đang tự động bật Đêm MIP tiết kiệm pin",
      mapSpeedSection = "Bản đồ vector & Tốc độ",
      showVectorMapLabel = "Hiện bản đồ đường phố vector",
      showVectorMapDesc = "Chiếu Heading-Up từ Overpass API (< 400 bytes)",
      zoomRadiusLabel = "Bán kính thu phóng bản đồ",
      showSpeedLabel = "Hiện tốc độ tức thời",
      speedUnitLabel = "Đơn vị tốc độ",
      stripAccentsLabel = "Bỏ dấu tiếng Việt tên đường",
      stripAccentsDesc = "Chống lỗi ký tự '?' trên đồng hồ xách tay",
      alertsPowerSection = "Cảnh báo rung & Tối ưu pin",
      vibrationLevelLabel = "Mức rung trên đồng hồ",
      alertFarLabel = "Mốc rung sớm (m)",
      alertNearLabel = "Mốc rung gần ngã rẽ (m)",
      updateRateLabel = "Tần suất gửi khi chạy",
      updateRateStationaryNote = "Tự động giãn thành 5 giây/lần khi xe dừng (<= 3 km/h)",
      permissionsSection = "Quyền hệ thống (ColorOS / Android 14–16)",
      permNotificationTitle = "Quyền đọc thông báo Google Maps",
      permNotificationHint = "Nếu nút gạt bị khóa trên ColorOS: Mở Chi tiết ứng dụng > dấu 3 chấm > Cho phép cài đặt bị hạn chế.",
      permLocationTitle = "Quyền vị trí GPS chính xác",
      permBluetoothTitle = "Quyền Bluetooth Garmin Connect",
      permPostNotifTitle = "Quyền thông báo chạy nền",
      permBatteryTitle = "Tắt giới hạn pin chạy nền",
      permBatteryHint = "ColorOS không đồng bộ cờ Android chuẩn: Mở Chi tiết ứng dụng > Pin > Cho phép hoạt động nền, sau đó bấm 'Đã bật trên máy'.",
      permBatteryConfirmOem = "Đã bật trên máy",
      permBatterySystemList = "DS tối ưu pin",
      permGranted = "Đã cấp",
      permGrantedOem = "Đã xác nhận (ColorOS)",
      permMissing = "Chưa cấp",
      permConfigure = "Cấp quyền",
      openWatchApp = "Mở app đồng hồ",
      missingPermsBanner = "Cần cấp quyền Bluetooth & Thông báo trong tab Hệ thống để đồng bộ thực tế với đồng hồ.",
      logsTitle = "Nhật ký truyền Connect IQ",
      logsSubtitle = "Luồng gói tin Bluetooth thực tế (< 400 bytes/gói)",
      pingWatch = "Ping đồng hồ",
      reconnectWatch = "Khôi phục kết nối",
      clearLogs = "Xóa nhật ký",
      logsEmpty = "Chưa có gói tin nào. Hãy chọn kịch bản hoặc bấm Ping đồng hồ.",
    )

  private val EnglishStrings =
    UiStrings(
      tabDashboard = "Navigate",
      tabStudio = "Watch Studio",
      tabSettings = "Settings",
      tabLogs = "Logs",
      dashboardTitle = "fēnix HUD",
      dashboardSubtitle = "E-Bike Companion Navigation Host",
      watchCardTitle = "Garmin fēnix 5 Plus",
      packetsSentLabel = "Packets Sent",
      heartbeatLabel = "Heartbeat",
      openGoogleMaps = "Open Google Maps",
      simSectionTitle = "Simulate Route Scenarios",
      simAutoPlayStart = "Auto Step",
      simAutoPlayStop = "Pause",
      gpsLiveStart = "Start Live GPS",
      gpsLiveStop = "Stop Live GPS",
      continueNextLeg = "Continue Next Leg",
      telemetryCardTitle = "Active Telemetry",
      streetLabel = "Street",
      remainingLabel = "Remaining",
      etaLabel = "ETA",
      speedLabel = "Speed",
      historyTitle = "Trip History",
      historySaveCurrent = "Save Trip",
      historyClear = "Clear All",
      historyEmpty = "No local trips recorded yet.",
      studioTitle = "Watch Studio 240×240",
      studioSubtitle = "Live interactive fēnix 5 Plus bezel preview",
      studioScenarioChipTitle = "Quick Preview Scenario",
      hudStyleTitle = "HUD Layout Style",
      colorThemeTitle = "MIP Color Palette",
      textPresetTitle = "Typography & Scale",
      syncNowButton = "Sync Now to Watch",
      syncedToast = "Configuration pushed to Garmin fēnix 5 Plus",
      settingsTitle = "System & Parameters",
      settingsAppearanceSection = "Appearance & Language",
      languageLabel = "App Language",
      themeModeLabel = "Light / Dark Theme",
      autoNightTitle = "Auto Night MIP Mode (Watch + App)",
      autoNightDesc = "Deep black background with high-contrast route to maximize night battery",
      autoNightTriggerLabel = "Automatic night trigger",
      autoNightActiveBadge = "Night MIP Active",
      autoNightDayBadge = "Daylight Active",
      nightMipStudioBadge = "Auto Night MIP Power-Save Active",
      mapSpeedSection = "Vector Map & Speed",
      showVectorMapLabel = "Show Vector Street Map",
      showVectorMapDesc = "Heading-Up Overpass projection (< 400 bytes)",
      zoomRadiusLabel = "Map Zoom Radius",
      showSpeedLabel = "Show Live Speed",
      speedUnitLabel = "Speed Unit",
      stripAccentsLabel = "Strip Vietnamese Diacritics",
      stripAccentsDesc = "Prevents '?' glyphs on non-Vietnamese watch fonts",
      alertsPowerSection = "Vibration Alerts & Battery",
      vibrationLevelLabel = "Watch Vibration Level",
      alertFarLabel = "Early Alert Distance (m)",
      alertNearLabel = "Final Turn Alert (m)",
      updateRateLabel = "Moving Update Rate",
      updateRateStationaryNote = "Auto-relaxes to 5s interval when stationary (<= 3 km/h)",
      permissionsSection = "System Permissions (ColorOS / Android 14–16)",
      permNotificationTitle = "Google Maps Notification Access",
      permNotificationHint = "If toggle is locked on ColorOS: App Info > 3-dot menu > Allow restricted settings first.",
      permLocationTitle = "Precise GPS Location",
      permBluetoothTitle = "Garmin Bluetooth Permission",
      permPostNotifTitle = "Foreground Notification Permission",
      permBatteryTitle = "Background Battery Unrestricted",
      permBatteryHint = "ColorOS uses its own toggle: Open App Info > Battery > Allow background activity, then tap 'Enabled on device'.",
      permBatteryConfirmOem = "Enabled on device",
      permBatterySystemList = "System list",
      permGranted = "Granted",
      permGrantedOem = "Confirmed (ColorOS)",
      permMissing = "Required",
      permConfigure = "Configure",
      openWatchApp = "Open Watch App",
      missingPermsBanner = "Grant Bluetooth & Notification permissions in System Settings to sync with your watch.",
      logsTitle = "Connect IQ Packet Stream",
      logsSubtitle = "Real-time Bluetooth telemetry packets (< 400 bytes)",
      pingWatch = "Ping Watch",
      reconnectWatch = "Reconnect",
      clearLogs = "Clear",
      logsEmpty = "No packets logged yet. Pick a scenario or tap Ping Watch.",
    )
}
