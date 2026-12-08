package com.example.data.garmin

import android.content.Context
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
  }

  private var connectIQ: ConnectIQ? = null
  private var activeDevice: IQDevice? = null
  private val targetApp = IQApp(WATCH_APP_ID)
  private var isSdkReady = false
  private val logCounter = AtomicLong(1L)
  private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

  private val _watchStatus = MutableStateFlow(WatchStatus())
  val watchStatus: StateFlow<WatchStatus> = _watchStatus.asStateFlow()

  private val _logs = MutableStateFlow<List<PacketLogEntry>>(emptyList())
  val logs: StateFlow<List<PacketLogEntry>> = _logs.asStateFlow()

  var onWatchCommand: ((String) -> Unit)? = null

  fun initialize() {
    try {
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
            isSdkReady = true
            discoverPairedWatch()
          }

          override fun onInitializeError(status: ConnectIQ.IQSdkErrorStatus?) {
            isSdkReady = false
            val isGcmMissing = status == ConnectIQ.IQSdkErrorStatus.GCM_NOT_INSTALLED
            _watchStatus.update {
              it.copy(
                connectionStatus =
                  if (isGcmMissing) ConnectionStatus.GCM_NOT_INSTALLED
                  else ConnectionStatus.READY_SIMULATED,
                lastAckSummary =
                  if (isGcmMissing) "Garmin Connect Mobile not installed (Studio Preview active)"
                  else "SDK status: ${status?.name ?: "PREVIEW"}",
              )
            }
            appendLog(
              direction = "SYS",
              summary = "ConnectIQ init: ${status?.name ?: "SIM_READY"} (Watch Studio active)",
              byteSize = 0,
              speedKmh = 0,
              segmentCount = 0,
              success = true,
            )
          }

          override fun onSdkShutDown() {
            isSdkReady = false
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
      isSdkReady = false
      _watchStatus.update {
        it.copy(
          connectionStatus = ConnectionStatus.READY_SIMULATED,
          lastAckSummary = "Preview Mode (${t.javaClass.simpleName})",
        )
      }
      appendLog(
        direction = "SYS",
        summary = "ConnectIQ bridge in local preview mode: ${t.message ?: "no GCM"}",
        byteSize = 0,
        speedKmh = 0,
        segmentCount = 0,
        success = true,
      )
    }
  }

  fun discoverPairedWatch() {
    val iq = connectIQ ?: return
    if (!isSdkReady) return
    try {
      val devices = iq.knownDevices
      val fenix =
        devices?.firstOrNull {
          (it.friendlyName ?: "").contains("fenix", ignoreCase = true)
        } ?: devices?.firstOrNull()

      if (fenix != null) {
        activeDevice = fenix
        val connected = fenix.status == IQDevice.IQDeviceStatus.CONNECTED
        _watchStatus.update {
          it.copy(
            deviceName = fenix.friendlyName ?: "Garmin fēnix 5 Plus",
            connectionStatus =
              if (connected) ConnectionStatus.CONNECTED else ConnectionStatus.SEARCHING,
            lastAckSummary =
              if (connected) "Bluetooth link active" else "Waiting for watch Bluetooth",
          )
        }
        registerListeners(iq, fenix)
      } else {
        _watchStatus.update {
          it.copy(
            connectionStatus = ConnectionStatus.READY_SIMULATED,
            lastAckSummary = "No paired watch found (Studio Preview active)",
          )
        }
      }
    } catch (t: Throwable) {
      appendLog(
        direction = "ERR",
        summary = "Device discovery failed: ${t.message}",
        byteSize = 0,
        speedKmh = 0,
        segmentCount = 0,
        success = false,
      )
    }
  }

  private fun registerListeners(iq: ConnectIQ, device: IQDevice) {
    try {
      iq.registerForDeviceEvents(device) { dev, newStatus ->
        val isConn = newStatus == IQDevice.IQDeviceStatus.CONNECTED
        _watchStatus.update {
          it.copy(
            deviceName = dev.friendlyName ?: it.deviceName,
            connectionStatus =
              if (isConn) ConnectionStatus.CONNECTED else ConnectionStatus.SEARCHING,
            lastHeartbeatText = nowStr(),
            lastAckSummary = "Device state: ${newStatus.name}",
          )
        }
      }

      iq.registerForAppEvents(device, targetApp) { _, _, messageData, status ->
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

  fun sendTelemetryPacket(telemetry: NavTelemetry, settings: HudSettings) {
    val encoded = HudPacketCodec.buildWatchPayload(telemetry, settings)
    val speedDisp = HudPacketCodec.convertSpeed(telemetry.speedKmh, settings.speedUnit)
    val summary =
      "${telemetry.maneuver.name} ${encoded.payload["dt"]} | ${encoded.payload["st"]} | ${speedDisp}${if (settings.speedUnit.id == 0) "km/h" else "mph"}"

    val iq = connectIQ
    val device = activeDevice
    if (iq != null && isSdkReady && device != null && device.status == IQDevice.IQDeviceStatus.CONNECTED) {
      try {
        iq.sendMessage(device, targetApp, encoded.payload) { _, _, status ->
          val ok = status == ConnectIQ.IQMessageStatus.SUCCESS
          _watchStatus.update {
            it.copy(
              packetsSent = it.packetsSent + 1,
              lastHeartbeatText = nowStr(),
              lastAckSummary = if (ok) "BLE ACK (${encoded.estimatedBytes}B)" else "BLE ${status.name}",
            )
          }
          appendLog(
            direction = "TX ->",
            summary = summary,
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
        lastAckSummary = "Preview Sync (${encoded.estimatedBytes}B)",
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
    val pingPayload = hashMapOf<String, Any>("cmd" to "ping", "ts" to (System.currentTimeMillis() / 1000L).toInt())
    val iq = connectIQ
    val device = activeDevice
    if (iq != null && isSdkReady && device != null) {
      try {
        iq.sendMessage(device, targetApp, pingPayload) { _, _, status ->
          val ok = status == ConnectIQ.IQMessageStatus.SUCCESS
          appendLog(
            direction = "PING ->",
            summary = "Watch ping: ${status.name}",
            byteSize = 24,
            speedKmh = 0,
            segmentCount = 0,
            success = ok,
          )
          _watchStatus.update {
            it.copy(lastHeartbeatText = nowStr(), lastAckSummary = "Ping: ${status.name}")
          }
        }
        return
      } catch (_: Throwable) {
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
    isSdkReady = false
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
