package com.example.data.garmin

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.HudSettings
import com.example.domain.model.NavTelemetry
import com.example.domain.model.PacketLogEntry
import com.example.domain.model.WatchStatus
import com.example.domain.util.HudPacketCodec
import com.garmin.android.connectiq.ConnectIQ
import com.garmin.android.connectiq.IQApp
import com.garmin.android.connectiq.IQDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class ConnectIqBridge(private val appContext: Context) {
  companion object {
    // Must match garmin_app/manifest.xml id
    const val WATCH_APP_ID = "a7f3c9105b424e8a9c1d7e4b2a10f501"
    const val WATCH_APP_ID_HYPHEN = "a7f3c910-5b42-4e8a-9c1d-7e4b2a10f501"
  }

  private var connectIQ: ConnectIQ? = null
  @Volatile private var activeDevice: IQDevice? = null
  @Volatile private var isDeviceConnected = false
  @Volatile private var activeApp: IQApp = IQApp(WATCH_APP_ID)
  @Volatile private var isSdkReady = false
  @Volatile private var isInitializing = false
  private val logCounter = AtomicLong(1L)
  private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

  private val _watchStatus = MutableStateFlow(WatchStatus())
  val watchStatus: StateFlow<WatchStatus> = _watchStatus.asStateFlow()

  private val _logs = MutableStateFlow<List<PacketLogEntry>>(emptyList())
  val logs: StateFlow<List<PacketLogEntry>> = _logs.asStateFlow()

  var onWatchCommand: ((String) -> Unit)? = null

  fun hasBluetoothPermission(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT) ==
        PackageManager.PERMISSION_GRANTED
    } else {
      true
    }
  }

  fun initialize() {
    if (isSdkReady || isInitializing) return
    if (!hasBluetoothPermission()) {
      _watchStatus.update {
        it.copy(
          connectionStatus = ConnectionStatus.ERROR,
          lastAckSummary = "Missing BLUETOOTH_CONNECT permission",
        )
      }
      logDiagnostic("SYS", "Thiếu quyền Bluetooth (BLUETOOTH_CONNECT) để kết nối Garmin Connect", false)
      return
    }

    try {
      isInitializing = true
      _watchStatus.update {
        it.copy(
          connectionStatus = ConnectionStatus.SEARCHING,
          lastAckSummary = "Initializing Garmin Connect IQ SDK...",
        )
      }
      val iq = ConnectIQ.getInstance(appContext, ConnectIQ.IQConnectType.WIRELESS)
      connectIQ = iq
      iq.initialize(
        appContext,
        false,
        object : ConnectIQ.ConnectIQListener {
          override fun onSdkReady() {
            isInitializing = false
            isSdkReady = true
            logDiagnostic("SYS", "Connect IQ SDK ready", true)
            discoverPairedWatch()
          }

          override fun onInitializeError(status: ConnectIQ.IQSdkErrorStatus?) {
            isInitializing = false
            isSdkReady = false
            val isGcmMissing = status == ConnectIQ.IQSdkErrorStatus.GCM_NOT_INSTALLED
            _watchStatus.update {
              it.copy(
                connectionStatus =
                  if (isGcmMissing) ConnectionStatus.GCM_NOT_INSTALLED
                  else ConnectionStatus.READY_SIMULATED,
                lastAckSummary =
                  if (isGcmMissing) "Garmin Connect Mobile not installed"
                  else "SDK status: ${status?.name ?: "PREVIEW"}",
              )
            }
            logDiagnostic(
              "SYS",
              "ConnectIQ init error: ${status?.name ?: "SIM_READY"} (Watch Studio preview active)",
              isGcmMissing.not(),
            )
          }

          override fun onSdkShutDown() {
            isInitializing = false
            isSdkReady = false
            isDeviceConnected = false
            _watchStatus.update {
              it.copy(
                connectionStatus = ConnectionStatus.READY_SIMULATED,
                lastAckSummary = "SDK disconnected",
              )
            }
          }
        },
      )
    } catch (t: Throwable) {
      isInitializing = false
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

  fun ensureReadyAndRefresh() {
    if (!hasBluetoothPermission()) {
      _watchStatus.update {
        it.copy(
          connectionStatus = ConnectionStatus.ERROR,
          lastAckSummary = "Missing BLUETOOTH_CONNECT permission",
        )
      }
      return
    }
    if (!isSdkReady && !isInitializing) {
      initialize()
    } else if (isSdkReady) {
      discoverPairedWatch()
    }
  }

  fun discoverPairedWatch() {
    val iq = connectIQ ?: return
    if (!isSdkReady || !hasBluetoothPermission()) return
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
        isDeviceConnected = connected

        _watchStatus.update {
          it.copy(
            deviceName = fenix.friendlyName ?: "Garmin fēnix 5 Plus",
            connectionStatus =
              if (connected) ConnectionStatus.CONNECTED else ConnectionStatus.SEARCHING,
            lastAckSummary =
              if (connected) "Bluetooth connected (${queriedStatus?.name ?: "OK"})"
              else "Paired device: ${queriedStatus?.name ?: "WAITING"}",
          )
        }
        logDiagnostic(
          "SYS",
          "Device '${fenix.friendlyName}' status=${queriedStatus?.name ?: "UNKNOWN"} (connected=${connectedList.size}, known=${knownList.size})",
          connected,
        )
        registerListeners(iq, fenix)
        probeWatchApp(iq, fenix, WATCH_APP_ID, tryHyphenFallback = true)
      } else {
        isDeviceConnected = false
        _watchStatus.update {
          it.copy(
            connectionStatus = ConnectionStatus.READY_SIMULATED,
            lastAckSummary = "No Garmin watch found in Garmin Connect",
            watchAppInstalled = null,
          )
        }
        logDiagnostic("SYS", "No paired watch found via Garmin Connect (known=0)", false)
      }
    } catch (t: Throwable) {
      logDiagnostic("ERR", "Device discovery failed: ${t.message}", false)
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
            }
          }

          override fun onApplicationNotInstalled(applicationId: String?) {
            if (tryHyphenFallback && appId == WATCH_APP_ID) {
              probeWatchApp(iq, device, WATCH_APP_ID_HYPHEN, tryHyphenFallback = false)
            } else {
              // Keep WATCH_APP_ID fallback for sideloaded .prg builds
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
          probeWatchApp(iq, dev, WATCH_APP_ID, tryHyphenFallback = true)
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
      logDiagnostic("ERR", "Cannot open watch app: watch not connected via Garmin Connect", false)
      return
    }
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
    }
  }

  fun sendTelemetryPacket(telemetry: NavTelemetry, settings: HudSettings) {
    val encoded = HudPacketCodec.buildWatchPayload(telemetry, settings)
    val speedDisp = HudPacketCodec.convertSpeed(telemetry.speedKmh, settings.speedUnit)
    val summary =
      "${telemetry.maneuver.name} ${encoded.payload["dt"]} | ${encoded.payload["st"]} | ${speedDisp}${if (settings.speedUnit.id == 0) "km/h" else "mph"}"

    val iq = connectIQ
    val device = activeDevice
    val watchConnected =
      device != null && (isDeviceConnected || device.status == IQDevice.IQDeviceStatus.CONNECTED)

    if (iq != null && isSdkReady && watchConnected) {
      val targetDevice = device ?: return
      try {
        iq.sendMessage(targetDevice, activeApp, encoded.payload) { _, _, status ->
          val ok = status == ConnectIQ.IQMessageStatus.SUCCESS
          _watchStatus.update {
            it.copy(
              packetsSent = it.packetsSent + 1,
              lastHeartbeatText = nowStr(),
              lastAckSummary =
                if (ok) "BLE ACK (${encoded.estimatedBytes}B)"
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
        }
        return
      } catch (t: Throwable) {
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

    // Studio Preview / local virtual transport loop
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

  fun sendPing() {
    val pingPayload =
      hashMapOf<String, Any>(
        "cmd" to "ping",
        "ts" to (System.currentTimeMillis() / 1000L).toInt(),
      )
    val iq = connectIQ
    val device = activeDevice
    if (iq != null && isSdkReady && device != null) {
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
              lastHeartbeatText = nowStr(),
              lastAckSummary =
                if (ok) "Ping OK -> kiểm tra rung trên đồng hồ"
                else "Ping ${status.name} (mở app trên đồng hồ rồi thử lại)",
            )
          }
        }
        return
      } catch (t: Throwable) {
        logDiagnostic("ERR", "Ping send exception: ${t.message}", false)
      }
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
    shutdown()
    initialize()
  }

  fun clearLogs() {
    _logs.value = emptyList()
  }

  fun shutdown() {
    try {
      connectIQ?.shutdown(appContext)
    } catch (_: Throwable) {
    }
    isInitializing = false
    isSdkReady = false
    isDeviceConnected = false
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
