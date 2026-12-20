package com.example.data.garmin

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.HudSettings
import com.example.domain.model.NavTelemetry
import com.example.domain.model.PacketLogEntry
import com.example.domain.model.VectorSegment
import com.example.domain.model.WatchStatus
import com.example.domain.util.HudPacketCodec
import com.garmin.android.connectiq.ConnectIQ
import com.garmin.android.connectiq.IQApp
import com.garmin.android.connectiq.IQDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

class ConnectIqBridge(private val appContext: Context) {
  companion object {
    // Must match garmin_app/manifest.xml id
    const val WATCH_APP_ID = "a7f3c9105b424e8a9c1d7e4b2a10f501"
    const val WATCH_APP_ID_HYPHEN = "a7f3c910-5b42-4e8a-9c1d-7e4b2a10f501"
    private const val DISCOVERY_THROTTLE_MS = 850L
    private const val TX_STALE_TIMEOUT_MS = 1500L
  }

  private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mainHandler = Handler(Looper.getMainLooper())

  private var connectIQ: ConnectIQ? = null
  @Volatile private var activeDevice: IQDevice? = null
  @Volatile private var registeredDeviceId: Long = -1L
  @Volatile private var isDeviceConnected = false
  @Volatile private var activeApp: IQApp = IQApp(WATCH_APP_ID)
  @Volatile private var isSdkReady = false
  private val isInitializing = AtomicBoolean(false)
  private val isDiscovering = AtomicBoolean(false)
  private val isTxInFlight = AtomicBoolean(false)
  @Volatile private var txStartedAtMs: Long = 0L
  @Volatile private var pendingTx: Pair<NavTelemetry, HudSettings>? = null
  @Volatile private var lastSentSemanticKey: String = ""
  @Volatile private var lastSentRoadsQuantizedHash: Int = 0
  @Volatile private var lastSentSettingsHash: Int = 0
  @Volatile private var lastSentAtMs: Long = 0L
  @Volatile private var packetsSinceRoadSync: Int = 0
  @Volatile private var packetsSinceSettingsSync: Int = 0
  @Volatile private var lastDiscoveryMs: Long = 0L

  private val logCounter = AtomicLong(1L)
  private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

  private val _watchStatus = MutableStateFlow(WatchStatus())
  val watchStatus: StateFlow<WatchStatus> = _watchStatus.asStateFlow()

  private val _logs = MutableStateFlow<List<PacketLogEntry>>(emptyList())
  val logs: StateFlow<List<PacketLogEntry>> = _logs.asStateFlow()

  var onWatchCommand: ((String) -> Unit)? = null
  var onWatchConnected: (() -> Unit)? = null

  fun hasBluetoothPermission(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT) ==
        PackageManager.PERMISSION_GRANTED
    } else {
      true
    }
  }

  fun initialize() {
    if (isSdkReady) return
    if (!hasBluetoothPermission()) {
      _watchStatus.update {
        it.copy(
          connectionStatus = ConnectionStatus.ERROR,
          lastAckSummary = "Thiếu quyền Bluetooth (BLUETOOTH_CONNECT)",
        )
      }
      logDiagnostic("SYS", "Thiếu quyền Bluetooth (BLUETOOTH_CONNECT) để kết nối Garmin Connect", false)
      return
    }
    if (!isInitializing.compareAndSet(false, true)) return

    _watchStatus.update {
      it.copy(
        connectionStatus = ConnectionStatus.SEARCHING,
        lastAckSummary = "Đang kết nối nhanh Garmin Connect IQ...",
      )
    }

    mainHandler.post {
      try {
        val iq = ConnectIQ.getInstance(appContext, ConnectIQ.IQConnectType.WIRELESS)
        connectIQ = iq
        iq.initialize(
          appContext,
          false,
          object : ConnectIQ.ConnectIQListener {
            override fun onSdkReady() {
              isInitializing.set(false)
              isSdkReady = true
              logDiagnostic("SYS", "Connect IQ SDK ready", true)
              discoverPairedWatch(force = true)
            }

            override fun onInitializeError(status: ConnectIQ.IQSdkErrorStatus?) {
              isInitializing.set(false)
              isSdkReady = false
              val isGcmMissing = status == ConnectIQ.IQSdkErrorStatus.GCM_NOT_INSTALLED
              _watchStatus.update {
                it.copy(
                  connectionStatus =
                    if (isGcmMissing) ConnectionStatus.GCM_NOT_INSTALLED
                    else ConnectionStatus.READY_SIMULATED,
                  lastAckSummary =
                    if (isGcmMissing) "Chưa cài Garmin Connect Mobile"
                    else "Studio Preview (${status?.name ?: "SIM"})",
                )
              }
              logDiagnostic(
                "SYS",
                "ConnectIQ init: ${status?.name ?: "SIM_READY"} (Watch Studio active)",
                !isGcmMissing,
              )
            }

            override fun onSdkShutDown() {
              isInitializing.set(false)
              isSdkReady = false
              isDeviceConnected = false
              registeredDeviceId = -1L
              _watchStatus.update {
                it.copy(
                  connectionStatus = ConnectionStatus.READY_SIMULATED,
                  lastAckSummary = "SDK disconnected",
                )
              }
            }
          },
        )
        mainHandler.postDelayed({
          if (isInitializing.compareAndSet(true, false) && !isSdkReady) {
            _watchStatus.update {
              it.copy(
                connectionStatus = ConnectionStatus.READY_SIMULATED,
                lastAckSummary = "Garmin Connect chưa phản hồi (Preview active)",
              )
            }
            logDiagnostic("SYS", "Garmin Connect init timed out — falling back to Preview", false)
          }
        }, 4500L)
      } catch (t: Throwable) {
        isInitializing.set(false)
        isSdkReady = false
        _watchStatus.update {
          it.copy(
            connectionStatus = ConnectionStatus.READY_SIMULATED,
            lastAckSummary = "Preview Mode (${t.javaClass.simpleName})",
          )
        }
        logDiagnostic(
          "SYS",
          "ConnectIQ bridge in local preview mode: ${t.message ?: t.javaClass.simpleName}",
          true,
        )
      }
    }
  }

  fun ensureReadyAndRefresh() {
    if (!hasBluetoothPermission()) {
      _watchStatus.update {
        it.copy(
          connectionStatus = ConnectionStatus.ERROR,
          lastAckSummary = "Thiếu quyền Bluetooth (BLUETOOTH_CONNECT)",
        )
      }
      return
    }
    if (!isSdkReady && !isInitializing.get()) {
      initialize()
    } else if (isSdkReady) {
      discoverPairedWatch(force = false)
    }
  }

  fun discoverPairedWatch(force: Boolean = false) {
    val iq = connectIQ ?: return
    if (!isSdkReady || !hasBluetoothPermission()) return

    val now = System.currentTimeMillis()
    if (!force && (now - lastDiscoveryMs) < DISCOVERY_THROTTLE_MS) return
    if (!isDiscovering.compareAndSet(false, true)) return
    lastDiscoveryMs = now

    ioScope.launch {
      try {
        val connectedList = runCatching { iq.connectedDevices }.getOrNull().orEmpty()
        val knownList = runCatching { iq.knownDevices }.getOrNull().orEmpty()

        val fenix =
          connectedList.firstOrNull { (it.friendlyName ?: "").contains("fenix", ignoreCase = true) }
            ?: connectedList.firstOrNull()
            ?: knownList.firstOrNull { (it.friendlyName ?: "").contains("fenix", ignoreCase = true) }
            ?: knownList.firstOrNull()

        if (fenix != null) {
          activeDevice = fenix
          val queriedStatus = runCatching { iq.getDeviceStatus(fenix) }.getOrNull() ?: fenix.status
          val connected =
            connectedList.any { it.deviceIdentifier == fenix.deviceIdentifier } ||
              queriedStatus == IQDevice.IQDeviceStatus.CONNECTED
          val wasConnected = isDeviceConnected
          isDeviceConnected = connected

          _watchStatus.update {
            it.copy(
              deviceName = fenix.friendlyName ?: "Garmin fēnix 5 Plus",
              connectionStatus =
                if (connected) ConnectionStatus.CONNECTED else ConnectionStatus.SEARCHING,
              lastAckSummary =
                if (connected) "Bluetooth đã kết nối (${queriedStatus?.name ?: "OK"})"
                else "Đã ghép đôi: ${queriedStatus?.name ?: "WAITING"}",
            )
          }
          logDiagnostic(
            "SYS",
            "Device '${fenix.friendlyName}' status=${queriedStatus?.name ?: "UNKNOWN"} (connected=${connectedList.size}, known=${knownList.size})",
            connected,
          )
          if (registeredDeviceId != fenix.deviceIdentifier) {
            registeredDeviceId = fenix.deviceIdentifier
            registerListeners(iq, fenix)
          }
          probeWatchApp(iq, fenix, WATCH_APP_ID, tryHyphenFallback = true)
          if (connected && !wasConnected) {
            resetTxCaches()
            onWatchConnected?.invoke()
          }
        } else {
          isDeviceConnected = false
          _watchStatus.update {
            it.copy(
              connectionStatus = ConnectionStatus.READY_SIMULATED,
              lastAckSummary = "Không thấy đồng hồ trong Garmin Connect",
              watchAppInstalled = null,
            )
          }
          logDiagnostic("SYS", "No paired watch found via Garmin Connect (known=0)", false)
        }
      } catch (t: Throwable) {
        logDiagnostic("ERR", "Device discovery failed: ${t.message}", false)
      } finally {
        isDiscovering.set(false)
      }
    }
  }

  private fun probeWatchApp(
    iq: ConnectIQ,
    device: IQDevice,
    appId: String,
    tryHyphenFallback: Boolean,
  ) {
    try {
      iq.getApplicationInfo(
        appId,
        device,
        object : ConnectIQ.IQApplicationInfoListener {
          override fun onApplicationInfoReceived(app: IQApp?) {
            if (app != null) {
              activeApp = app
              val installed = app.status == IQApp.IQAppStatus.INSTALLED
              _watchStatus.update { it.copy(watchAppInstalled = installed) }
              registerAppMessageListener(iq, device, app)
              logDiagnostic(
                "SYS",
                "Watch app resolved: id=$appId status=${app.status.name} v=${app.version()}",
                installed,
              )
              if (installed && isDeviceConnected) {
                resetTxCaches()
                onWatchConnected?.invoke()
              }
            }
          }

          override fun onApplicationNotInstalled(applicationId: String?) {
            if (tryHyphenFallback && appId == WATCH_APP_ID) {
              probeWatchApp(iq, device, WATCH_APP_ID_HYPHEN, tryHyphenFallback = false)
            } else {
              activeApp = IQApp(WATCH_APP_ID)
              _watchStatus.update { it.copy(watchAppInstalled = false) }
              registerAppMessageListener(iq, device, IQApp(WATCH_APP_ID))
              registerAppMessageListener(iq, device, IQApp(WATCH_APP_ID_HYPHEN))
              logDiagnostic(
                "SYS",
                "GCM reported app not in Connect IQ store index (sideloaded .prg fallback kept)",
                false,
              )
            }
          }
        },
      )
    } catch (t: Throwable) {
      logDiagnostic("SYS", "getApplicationInfo failed: ${t.message}", false)
    }
  }

  private fun registerListeners(iq: ConnectIQ, device: IQDevice) {
    try {
      iq.registerForDeviceEvents(device) { dev, newStatus ->
        activeDevice = dev
        val isConn = newStatus == IQDevice.IQDeviceStatus.CONNECTED
        isDeviceConnected = isConn
        _watchStatus.update {
          it.copy(
            deviceName = dev.friendlyName ?: it.deviceName,
            connectionStatus =
              if (isConn) ConnectionStatus.CONNECTED else ConnectionStatus.SEARCHING,
            lastHeartbeatText = nowStr(),
            lastAckSummary = "Device state: ${newStatus.name}",
          )
        }
        logDiagnostic("BLE", "Watch state -> ${newStatus.name}", isConn)
        if (isConn) {
          resetTxCaches()
          ioScope.launch { probeWatchApp(iq, dev, WATCH_APP_ID, tryHyphenFallback = true) }
          onWatchConnected?.invoke()
        }
      }

      registerAppMessageListener(iq, device, activeApp)
    } catch (t: Throwable) {
      logDiagnostic("ERR", "Listener registration failed: ${t.message}", false)
    }
  }

  private fun registerAppMessageListener(iq: ConnectIQ, device: IQDevice, app: IQApp) {
    try {
      iq.registerForAppEvents(device, app) { _, _, messageData, status ->
        if (status == ConnectIQ.IQMessageStatus.SUCCESS && !messageData.isNullOrEmpty()) {
          val first = messageData.firstOrNull()
          val cmd =
            when (first) {
              is Map<*, *> -> (first["cmd"] ?: first["action"])?.toString()
              else -> first?.toString()
            }
          if (!cmd.isNullOrBlank()) {
            appendLog(
              direction = "RX <-",
              summary = "Watch command: $cmd",
              byteSize = cmd.toByteArray().size,
              speedKmh = 0,
              segmentCount = 0,
              success = true,
            )
            _watchStatus.update {
              it.copy(lastHeartbeatText = nowStr(), lastAckSummary = "RX: $cmd")
            }
            onWatchCommand?.invoke(cmd)
          }
        }
      }
    } catch (_: Throwable) {
    }
  }

  fun launchWatchApp() {
    val iq = connectIQ
    val device = activeDevice
    if (iq == null || !isSdkReady || device == null) {
      val reason =
        if (!hasBluetoothPermission()) "Thiếu quyền Bluetooth — mở tab Hệ thống để cấp"
        else "Chưa kết nối Garmin Connect — mở app fēnix HUD thủ công trên đồng hồ"
      _watchStatus.update {
        it.copy(lastHeartbeatText = nowStr(), lastAckSummary = reason)
      }
      logDiagnostic("ERR", reason, false)
      return
    }
    _watchStatus.update {
      it.copy(lastHeartbeatText = nowStr(), lastAckSummary = "Đang gửi lệnh mở app đồng hồ...")
    }
    ioScope.launch {
      try {
        iq.openApplication(device, activeApp) { _, _, status ->
          val ok = status == ConnectIQ.IQOpenApplicationStatus.PROMPT_SHOWN_ON_DEVICE ||
            status == ConnectIQ.IQOpenApplicationStatus.APP_IS_ALREADY_RUNNING
          logDiagnostic("SYS", "openApplication -> ${status?.name ?: "NULL"}", ok)
          _watchStatus.update {
            it.copy(
              lastHeartbeatText = nowStr(),
              lastAckSummary = "Open Watch App: ${status?.name ?: "SENT"}",
            )
          }
        }
      } catch (t: Throwable) {
        logDiagnostic("ERR", "openApplication error: ${t.message}", false)
        _watchStatus.update {
          it.copy(lastAckSummary = "Open App error: ${t.message}")
        }
      }
    }
  }

  fun sendTelemetryPacket(telemetry: NavTelemetry, settings: HudSettings, forceImmediate: Boolean = false) {
    val iq = connectIQ
    val device = activeDevice
    val watchConnected =
      device != null && (isDeviceConnected || device.status == IQDevice.IQDeviceStatus.CONNECTED)

    if (iq != null && isSdkReady && watchConnected) {
      val targetDevice = device ?: return
      val now = System.currentTimeMillis()
      if (isTxInFlight.get() && (now - txStartedAtMs) < TX_STALE_TIMEOUT_MS) {
        pendingTx = telemetry to settings
        return
      }
      dispatchBleTelemetry(iq, targetDevice, telemetry, settings, forceImmediate)
      return
    }

    // Studio Preview / local virtual transport loop
    val encoded = HudPacketCodec.buildWatchPayload(telemetry, settings, includeRoads = true, includeSettings = true)
    val speedDisp = HudPacketCodec.convertSpeed(telemetry.speedKmh, settings.speedUnit)
    val summary =
      "${telemetry.maneuver.name} ${encoded.payload["dt"]} | ${encoded.payload["st"]} | ${speedDisp}${if (settings.speedUnit.id == 0) "km/h" else "mph"}"
    _watchStatus.update {
      it.copy(
        packetsSent = it.packetsSent + 1,
        lastHeartbeatText = nowStr(),
        lastAckSummary =
          if (device != null) "Waiting BLE link (${encoded.estimatedBytes}B)"
          else "Preview Sync (${encoded.estimatedBytes}B)",
      )
    }
    appendLog(
      direction = "TX (SIM)",
      summary = summary,
      byteSize = encoded.estimatedBytes,
      speedKmh = telemetry.speedKmh,
      segmentCount = encoded.segmentCount,
      success = true,
    )
  }

  private fun quantizeRoadsHash(roads: List<VectorSegment>): Int {
    if (roads.isEmpty()) return 0
    var h = 17
    for (s in roads) {
      h = 31 * h + (s.x1 / 2)
      h = 31 * h + (s.y1 / 2)
      h = 31 * h + (s.x2 / 2)
      h = 31 * h + (s.y2 / 2)
      h = 31 * h + (if (s.isPrimary) 1 else 0)
    }
    return h
  }

  private fun dispatchBleTelemetry(
    iq: ConnectIQ,
    targetDevice: IQDevice,
    telemetry: NavTelemetry,
    settings: HudSettings,
    forceImmediate: Boolean = false,
  ) {
    val now = System.currentTimeMillis()
    val quantizedRoadsHash = quantizeRoadsHash(telemetry.vectorRoads)
    val settingsHash = settings.hashCode()
    val headingBucket = (((telemetry.bearingDeg.roundToInt() % 360) + 360) % 360) / 5
    val semanticKey =
      "${telemetry.maneuver.code}|${telemetry.distanceToTurnMeters}|${telemetry.streetName}|${telemetry.speedKmh}|$headingBucket|$settingsHash|$quantizedRoadsHash"

    // Skip identical packets when stationary for up to 6s to save BLE radio battery
    if (!forceImmediate && semanticKey == lastSentSemanticKey && (now - lastSentAtMs) < 6000L) {
      return
    }

    val includeRoads =
      forceImmediate ||
        (quantizedRoadsHash != lastSentRoadsQuantizedHash) ||
        (packetsSinceRoadSync >= 10) ||
        (telemetry.vectorRoads.isNotEmpty() && lastSentRoadsQuantizedHash == 0)

    val includeSettings =
      forceImmediate ||
        (lastSentAtMs == 0L) ||
        (settingsHash != lastSentSettingsHash) ||
        (packetsSinceSettingsSync >= 12)

    val encoded =
      HudPacketCodec.buildWatchPayload(
        telemetry = telemetry,
        settings = settings,
        includeRoads = includeRoads,
        includeSettings = includeSettings,
      )
    val speedDisp = HudPacketCodec.convertSpeed(telemetry.speedKmh, settings.speedUnit)
    val modeTag = if (includeRoads) "VEC" else "DLT"
    val summary =
      "$modeTag ${telemetry.maneuver.name} ${encoded.payload["dt"]} | ${encoded.payload["st"]} | ${speedDisp}${if (settings.speedUnit.id == 0) "km/h" else "mph"}"

    isTxInFlight.set(true)
    txStartedAtMs = now

    ioScope.launch {
      try {
        iq.sendMessage(targetDevice, activeApp, encoded.payload) { _, _, status ->
          val ok = status == ConnectIQ.IQMessageStatus.SUCCESS
          if (ok) {
            lastSentSemanticKey = semanticKey
            lastSentAtMs = System.currentTimeMillis()
            if (includeRoads) {
              lastSentRoadsQuantizedHash = quantizedRoadsHash
              packetsSinceRoadSync = 0
            } else {
              packetsSinceRoadSync++
            }
            if (includeSettings) {
              lastSentSettingsHash = settingsHash
              packetsSinceSettingsSync = 0
            } else {
              packetsSinceSettingsSync++
            }
          }
          _watchStatus.update {
            it.copy(
              packetsSent = it.packetsSent + 1,
              lastHeartbeatText = nowStr(),
              lastAckSummary =
                if (ok) "BLE $modeTag (${encoded.estimatedBytes}B)"
                else "BLE ${status.name} — hãy mở app fēnix HUD trên đồng hồ",
            )
          }
          appendLog(
            direction = "TX ->",
            summary = if (ok) summary else "$summary [${status.name}]",
            byteSize = encoded.estimatedBytes,
            speedKmh = telemetry.speedKmh,
            segmentCount = encoded.segmentCount,
            success = ok,
          )
          isTxInFlight.set(false)
          val nextPending = pendingTx
          if (nextPending != null) {
            pendingTx = null
            dispatchBleTelemetry(iq, targetDevice, nextPending.first, nextPending.second)
          }
        }
      } catch (t: Throwable) {
        isTxInFlight.set(false)
        appendLog(
          direction = "ERR",
          summary = "BLE send error: ${t.message}",
          byteSize = encoded.estimatedBytes,
          speedKmh = telemetry.speedKmh,
          segmentCount = encoded.segmentCount,
          success = false,
        )
      }
    }
  }

  private fun resetTxCaches() {
    lastSentRoadsQuantizedHash = 0
    lastSentSettingsHash = 0
    lastSentSemanticKey = ""
    lastSentAtMs = 0L
    packetsSinceRoadSync = 0
    packetsSinceSettingsSync = 0
  }

  fun sendPing() {
    val pingPayload =
      hashMapOf<String, Any>(
        "cmd" to "ping",
        "ts" to (System.currentTimeMillis() / 1000L).toInt(),
      )
    val iq = connectIQ
    val device = activeDevice
    if (iq != null && isSdkReady && device != null) {
      _watchStatus.update {
        it.copy(lastHeartbeatText = nowStr(), lastAckSummary = "Đang gửi Ping BLE...")
      }
      ioScope.launch {
        try {
          iq.sendMessage(device, activeApp, pingPayload) { _, _, status ->
            val ok = status == ConnectIQ.IQMessageStatus.SUCCESS
            appendLog(
              direction = "PING ->",
              summary = "Watch ping: ${status.name} (appId=${activeApp.applicationId})",
              byteSize = 24,
              speedKmh = 0,
              segmentCount = 0,
              success = ok,
            )
            _watchStatus.update {
              it.copy(
                packetsSent = it.packetsSent + 1,
                lastHeartbeatText = nowStr(),
                lastAckSummary =
                  if (ok) "Ping OK -> kiểm tra rung trên đồng hồ"
                  else "Ping ${status.name} (mở app trên đồng hồ rồi thử lại)",
              )
            }
          }
        } catch (t: Throwable) {
          logDiagnostic("ERR", "Ping send exception: ${t.message}", false)
        }
      }
      return
    }
    _watchStatus.update {
      it.copy(
        packetsSent = it.packetsSent + 1,
        lastHeartbeatText = nowStr(),
        lastAckSummary = "Ping OK (Local Preview)",
      )
    }
    appendLog(
      direction = "PING (SIM)",
      summary = "Heartbeat ping verified (24 B)",
      byteSize = 24,
      speedKmh = 0,
      segmentCount = 0,
      success = true,
    )
  }

  fun logDiagnostic(direction: String, summary: String, success: Boolean) {
    appendLog(
      direction = direction,
      summary = summary,
      byteSize = 0,
      speedKmh = 0,
      segmentCount = 0,
      success = success,
    )
  }

  fun reconnect() {
    ioScope.launch {
      shutdownInternal()
      initialize()
    }
  }

  fun clearLogs() {
    _logs.value = emptyList()
  }

  fun shutdown() {
    ioScope.launch { shutdownInternal() }
  }

  private fun shutdownInternal() {
    try {
      connectIQ?.shutdown(appContext)
    } catch (_: Throwable) {
    }
    isInitializing.set(false)
    isDiscovering.set(false)
    isTxInFlight.set(false)
    pendingTx = null
    resetTxCaches()
    isSdkReady = false
    isDeviceConnected = false
    registeredDeviceId = -1L
  }

  private fun appendLog(
    direction: String,
    summary: String,
    byteSize: Int,
    speedKmh: Int,
    segmentCount: Int,
    success: Boolean,
  ) {
    val entry =
      PacketLogEntry(
        id = logCounter.getAndIncrement(),
        timestamp = nowStr(),
        direction = direction,
        summary = summary,
        byteSize = byteSize,
        speedKmh = speedKmh,
        segmentCount = segmentCount,
        success = success,
      )
    _logs.update { current -> (listOf(entry) + current).take(80) }
  }

  private fun nowStr(): String = timeFmt.format(Date())
}
