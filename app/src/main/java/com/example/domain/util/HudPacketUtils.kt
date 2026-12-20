package com.example.domain.util

import com.example.domain.model.HudSettings
import com.example.domain.model.NavTelemetry
import com.example.domain.model.SpeedUnit
import kotlin.math.roundToInt

object VietnameseTextUtils {
  private val replacements = mapOf(
    'á' to 'a', 'à' to 'a', 'ả' to 'a', 'ã' to 'a', 'ạ' to 'a',
    'ă' to 'a', 'ắ' to 'a', 'ằ' to 'a', 'ẳ' to 'a', 'ẵ' to 'a', 'ặ' to 'a',
    'â' to 'a', 'ấ' to 'a', 'ầ' to 'a', 'ẩ' to 'a', 'ẫ' to 'a', 'ậ' to 'a',
    'đ' to 'd',
    'é' to 'e', 'è' to 'e', 'ẻ' to 'e', 'ẽ' to 'e', 'ẹ' to 'e',
    'ê' to 'e', 'ế' to 'e', 'ề' to 'e', 'ể' to 'e', 'ễ' to 'e', 'ệ' to 'e',
    'í' to 'i', 'ì' to 'i', 'ỉ' to 'i', 'ĩ' to 'i', 'ị' to 'i',
    'ó' to 'o', 'ò' to 'o', 'ỏ' to 'o', 'õ' to 'o', 'ọ' to 'o',
    'ô' to 'o', 'ố' to 'o', 'ồ' to 'o', 'ổ' to 'o', 'ỗ' to 'o', 'ộ' to 'o',
    'ơ' to 'o', 'ớ' to 'o', 'ờ' to 'o', 'ở' to 'o', 'ỡ' to 'o', 'ợ' to 'o',
    'ú' to 'u', 'ù' to 'u', 'ủ' to 'u', 'ũ' to 'u', 'ụ' to 'u',
    'ư' to 'u', 'ứ' to 'u', 'ừ' to 'u', 'ử' to 'u', 'ữ' to 'u', 'ự' to 'u',
    'ý' to 'y', 'ỳ' to 'y', 'ỷ' to 'y', 'ỹ' to 'y', 'ỵ' to 'y',
    'Á' to 'A', 'À' to 'A', 'Ả' to 'A', 'Ã' to 'A', 'Ạ' to 'A',
    'Ă' to 'A', 'Ắ' to 'A', 'Ằ' to 'A', 'Ẳ' to 'A', 'Ẵ' to 'A', 'Ặ' to 'A',
    'Â' to 'A', 'Ấ' to 'A', 'Ầ' to 'A', 'Ẩ' to 'A', 'Ẫ' to 'A', 'Ậ' to 'A',
    'Đ' to 'D',
    'É' to 'E', 'È' to 'E', 'Ẻ' to 'E', 'Ẽ' to 'E', 'Ẹ' to 'E',
    'Ê' to 'E', 'Ế' to 'E', 'Ề' to 'E', 'Ể' to 'E', 'Ễ' to 'E', 'Ệ' to 'E',
    'Í' to 'I', 'Ì' to 'I', 'Ỉ' to 'I', 'Ĩ' to 'I', 'Ị' to 'I',
    'Ó' to 'O', 'Ò' to 'O', 'Ỏ' to 'O', 'Õ' to 'O', 'Ọ' to 'O',
    'Ô' to 'O', 'Ố' to 'O', 'Ồ' to 'O', 'Ổ' to 'O', 'Ỗ' to 'O', 'Ộ' to 'O',
    'Ơ' to 'O', 'Ớ' to 'O', 'Ờ' to 'O', 'Ở' to 'O', 'Ỡ' to 'O', 'Ợ' to 'O',
    'Ú' to 'U', 'Ù' to 'U', 'Ủ' to 'U', 'Ũ' to 'U', 'Ụ' to 'U',
    'Ư' to 'U', 'Ứ' to 'U', 'Ừ' to 'U', 'Ử' to 'U', 'Ữ' to 'U', 'Ự' to 'U',
    'Ý' to 'Y', 'Ỳ' to 'Y', 'Ỷ' to 'Y', 'Ỹ' to 'Y', 'Ỵ' to 'Y',
  )

  fun stripAccents(input: String): String {
    if (input.isEmpty()) return input
    val sb = StringBuilder(input.length)
    for (ch in input) {
      sb.append(replacements[ch] ?: ch)
    }
    return sb.toString()
  }

  fun formatStreetForWatch(street: String, strip: Boolean, maxChars: Int = 26): String {
    val clean = (if (strip) stripAccents(street) else street).trim()
    return if (clean.length <= maxChars) clean else clean.take(maxChars - 1) + "."
  }
}

object HudPacketCodec {
  private const val MAX_PACKET_BYTES = 390
  private const val MAX_SEGMENTS = 18

  data class EncodedPacket(
    val payload: HashMap<String, Any>,
    val estimatedBytes: Int,
    val segmentCount: Int,
  )

  fun formatDistanceShort(meters: Int): String {
    return if (meters >= 1000) {
      val km = meters / 1000.0
      String.format("%.1fkm", km)
    } else {
      "${meters.coerceAtLeast(0)}m"
    }
  }

  fun convertSpeed(speedKmh: Int, unit: SpeedUnit): Int {
    return if (unit == SpeedUnit.MPH) {
      (speedKmh * 0.621371f).roundToInt()
    } else {
      speedKmh
    }
  }

  fun buildWatchPayload(
    telemetry: NavTelemetry,
    settings: HudSettings,
    includeRoads: Boolean = true,
    includeSettings: Boolean = true,
  ): EncodedPacket {
    val streetForWatch = VietnameseTextUtils.formatStreetForWatch(
      telemetry.streetName,
      settings.stripVietnameseAccents,
      maxChars = 24,
    )
    val distText = formatDistanceShort(telemetry.distanceToTurnMeters)
    val displaySpeed = convertSpeed(telemetry.speedKmh, settings.speedUnit)
    val progressPct = (telemetry.progressFraction.coerceIn(0f, 1f) * 100f).roundToInt()
    val headingDeg = ((telemetry.bearingDeg.roundToInt() % 360) + 360) % 360
    val turnDelta = telemetry.headingDeltaDeg.roundToInt().coerceIn(-45, 45)

    val basePayload = hashMapOf<String, Any>(
      "m" to telemetry.maneuver.code,
      "d" to telemetry.distanceToTurnMeters.coerceAtLeast(0),
      "dt" to distText,
      "st" to streetForWatch,
      "sp" to displaySpeed.coerceAtLeast(0),
      "pr" to progressPct,
      "hd" to headingDeg,
      "td" to turnDelta,
      "pm" to 0,
    )

    if (includeSettings) {
      basePayload["su"] = settings.speedUnit.id
      basePayload["hs"] = settings.hudStyle.id
      basePayload["ct"] = settings.colorTheme.id
      basePayload["tp"] = settings.textPreset.id
      basePayload["sm"] = if (settings.showVectorMap) 1 else 0
      basePayload["ss"] = if (settings.showSpeed) 1 else 0
      basePayload["vl"] = settings.vibrationLevel.id
      basePayload["vf"] = settings.alertDistanceFarMeters
      basePayload["vn"] = settings.alertDistanceNearMeters
      basePayload["zm"] = settings.mapZoomRadiusMeters
      basePayload["nm"] = if (settings.colorTheme == com.example.domain.model.WatchColorTheme.NIGHT_ULTRA_MIP) 1 else 0
    }

    // Estimate fixed overhead: each key ~4 bytes + int 5 bytes or string length+3
    var fixedBytes = 16 // header
    for ((k, v) in basePayload) {
      fixedBytes += k.toByteArray(Charsets.UTF_8).size + 3
      fixedBytes += when (v) {
        is String -> v.toByteArray(Charsets.UTF_8).size + 3
        else -> 5
      }
    }

    var includedCount = 0
    var primaryMask = 0
    if (includeRoads && settings.showVectorMap) {
      val packedSegments = ArrayList<Int>(MAX_SEGMENTS * 4)
      val budgetForRoads = (MAX_PACKET_BYTES - fixedBytes - 8).coerceAtLeast(0)
      // Each segment is 4 ints (~4 * 4 bytes = 16 bytes in CIQ binary serialization)
      val maxByBudget = (budgetForRoads / 16).coerceIn(0, MAX_SEGMENTS)
      for (seg in telemetry.vectorRoads) {
        if (includedCount >= maxByBudget) break
        packedSegments.add(seg.x1.coerceIn(0, 240))
        packedSegments.add(seg.y1.coerceIn(0, 240))
        packedSegments.add(seg.x2.coerceIn(0, 240))
        packedSegments.add(seg.y2.coerceIn(0, 240))
        if (seg.isPrimary) {
          primaryMask = primaryMask or (1 shl includedCount)
        }
        includedCount++
      }
      basePayload["pm"] = primaryMask
      basePayload["rd"] = packedSegments
    } else if (settings.showVectorMap) {
      // Preserve primary mask for cached roads on watch
      for (seg in telemetry.vectorRoads.take(MAX_SEGMENTS)) {
        if (seg.isPrimary) {
          primaryMask = primaryMask or (1 shl includedCount)
        }
        includedCount++
      }
      basePayload["pm"] = primaryMask
      includedCount = 0
    }

    val roadBytes = if (includeRoads && settings.showVectorMap) 6 + (includedCount * 16) else 0
    val totalBytes = fixedBytes + roadBytes
    return EncodedPacket(
      payload = basePayload,
      estimatedBytes = totalBytes,
      segmentCount = includedCount,
    )
  }
}
