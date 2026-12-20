package com.example.domain.util

import com.example.domain.model.AutoNightTrigger
import com.example.domain.model.HudSettings
import com.example.domain.model.NightModeStatus
import com.example.domain.model.ThemeMode
import com.example.domain.model.WatchColorTheme
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/**
 * Pure offline astronomical sunset/sunrise + 18:00-06:00 schedule evaluator
 * with zero network calls and zero extra battery overhead.
 */
object NightModeEvaluator {
  private const val ZENITH_DEG = 90.833
  private const val SCHEDULE_SUNSET_MIN = 18 * 60 // 18:00
  private const val SCHEDULE_SUNRISE_MIN = 6 * 60 // 06:00

  fun evaluate(
    settings: HudSettings,
    latitude: Double,
    longitude: Double,
    nowMillis: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault(),
  ): NightModeStatus {
    val zoned = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zoneId)
    val nowMin = zoned.hour * 60 + zoned.minute

    if (!settings.autoNightEnabled) {
      return NightModeStatus(
        isNightActive = false,
        sunsetLabel = "18:00",
        sunriseLabel = "06:00",
        usingGpsSolar = false,
      )
    }

    val validGps =
      settings.autoNightTrigger == AutoNightTrigger.SOLAR_GPS &&
        (latitude != 0.0 || longitude != 0.0) &&
        latitude in -65.0..65.0 &&
        longitude in -180.0..180.0

    if (validGps) {
      val sunTimes = computeSunMinutesOfDay(zoned, latitude, longitude)
      if (sunTimes != null) {
        val (sunriseMin, sunsetMin) = sunTimes
        val isNight =
          if (sunsetMin > sunriseMin) {
            nowMin >= sunsetMin || nowMin < sunriseMin
          } else {
            nowMin >= sunsetMin && nowMin < sunriseMin
          }
        return NightModeStatus(
          isNightActive = isNight,
          sunsetLabel = formatMinutes(sunsetMin),
          sunriseLabel = formatMinutes(sunriseMin),
          usingGpsSolar = true,
        )
      }
    }

    // Fallback or explicit 18:00 - 06:00 schedule
    val isNightSchedule = nowMin >= SCHEDULE_SUNSET_MIN || nowMin < SCHEDULE_SUNRISE_MIN
    return NightModeStatus(
      isNightActive = isNightSchedule,
      sunsetLabel = "18:00",
      sunriseLabel = "06:00",
      usingGpsSolar = false,
    )
  }

  fun effectiveSettings(settings: HudSettings, nightStatus: NightModeStatus): HudSettings {
    if (!settings.autoNightEnabled || !nightStatus.isNightActive) return settings
    return settings.copy(
      themeMode = ThemeMode.DARK,
      colorTheme = WatchColorTheme.NIGHT_ULTRA_MIP,
    )
  }

  fun computeSunMinutesOfDay(
    zonedDateTime: ZonedDateTime,
    lat: Double,
    lon: Double,
  ): Pair<Int, Int>? {
    val dayOfYear = zonedDateTime.dayOfYear.toDouble()
    val offsetHours = zonedDateTime.offset.totalSeconds / 3600.0
    val sunriseMin = calcEventMinutes(dayOfYear, lat, lon, offsetHours, isSunrise = true) ?: return null
    val sunsetMin = calcEventMinutes(dayOfYear, lat, lon, offsetHours, isSunrise = false) ?: return null
    return sunriseMin to sunsetMin
  }

  private fun calcEventMinutes(
    dayOfYear: Double,
    lat: Double,
    lon: Double,
    offsetHours: Double,
    isSunrise: Boolean,
  ): Int? {
    val lngHour = lon / 15.0
    val t =
      if (isSunrise) dayOfYear + ((6.0 - lngHour) / 24.0)
      else dayOfYear + ((18.0 - lngHour) / 24.0)

    val m = (0.9856 * t) - 3.289
    val l = norm360(m + 1.916 * sinDeg(m) + 0.020 * sinDeg(2.0 * m) + 282.634)

    var ra = norm360(Math.toDegrees(atan(0.91764 * tanDeg(l))))
    val lQuad = floor(l / 90.0) * 90.0
    val raQuad = floor(ra / 90.0) * 90.0
    ra = (ra + (lQuad - raQuad)) / 15.0

    val sinDec = 0.39782 * sinDeg(l)
    val cosDec = cos(asin(sinDec))
    val cosH = (cosDeg(ZENITH_DEG) - (sinDec * sinDeg(lat))) / (cosDec * cosDeg(lat))
    if (cosH > 1.0 || cosH < -1.0) return null

    val h =
      if (isSunrise) (360.0 - Math.toDegrees(acos(cosH))) / 15.0
      else Math.toDegrees(acos(cosH)) / 15.0

    val localMeanTime = h + ra - (0.06571 * t) - 6.622
    val ut = ((localMeanTime - lngHour) % 24.0 + 24.0) % 24.0
    val localHours = ((ut + offsetHours) % 24.0 + 24.0) % 24.0
    return (localHours * 60.0).roundToInt().coerceIn(0, 1439)
  }

  private fun norm360(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0
  private fun sinDeg(deg: Double): Double = sin(Math.toRadians(deg))
  private fun cosDeg(deg: Double): Double = cos(Math.toRadians(deg))
  private fun tanDeg(deg: Double): Double = tan(Math.toRadians(deg))

  private fun formatMinutes(totalMin: Int): String {
    val clamped = ((totalMin % 1440) + 1440) % 1440
    val h = clamped / 60
    val m = clamped % 60
    return String.format("%02d:%02d", h, m)
  }
}
