package com.example

import com.example.data.network.GeoPoint
import com.example.data.network.RoadPolyline
import com.example.data.network.SimulatedRoadGenerator
import com.example.data.network.VectorMapProjector
import com.example.domain.model.AutoNightTrigger
import com.example.domain.model.HudSettings
import com.example.domain.model.ManeuverType
import com.example.domain.model.NavTelemetry
import com.example.domain.model.SimScenario
import com.example.domain.model.ThemeMode
import com.example.domain.model.WatchColorTheme
import com.example.domain.util.HudPacketCodec
import com.example.domain.util.NightModeEvaluator
import com.example.domain.util.VietnameseTextUtils
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
  @Test
  fun `packet codec stays under 400 bytes and strips Vietnamese accents`() {
    val roads =
      SimulatedRoadGenerator.buildScenarioRoads(SimScenario.URBAN_RIGHT, 10.7745, 106.7034, 120)
    val projected = VectorMapProjector.projectRoadsHeadingUp(roads, 10.7745, 106.7034, 0f, 200)
    val telemetry = NavTelemetry(
      streetName = "Đường Nguyễn Huệ",
      bearingDeg = 135f,
      headingDeltaDeg = 22f,
      vectorRoads = projected,
    )
    val encoded =
      HudPacketCodec.buildWatchPayload(telemetry, HudSettings(stripVietnameseAccents = true))

    assertTrue("Packet bytes (${encoded.estimatedBytes}) must be < 400", encoded.estimatedBytes < 400)
    assertTrue("Segment count (${encoded.segmentCount}) must be <= 18", encoded.segmentCount <= 18)
    assertTrue("Projected roads should not be empty", projected.isNotEmpty())
    assertEquals("Duong Nguyen Hue", encoded.payload["st"])
    assertEquals("Duong Nguyen Hue", VietnameseTextUtils.stripAccents("Đường Nguyễn Huệ"))
    assertEquals(135, encoded.payload["hd"])
    assertEquals(22, encoded.payload["td"])
    assertTrue("Primary road bitmask should be set", (encoded.payload["pm"] as Int) > 0)
  }

  @Test
  fun `delta packet omits unchanged road array for lower BLE latency`() {
    val roads =
      SimulatedRoadGenerator.buildScenarioRoads(SimScenario.URBAN_RIGHT, 10.7745, 106.7034, 120)
    val projected = VectorMapProjector.projectRoadsHeadingUp(roads, 10.7745, 106.7034, 0f, 200)
    val telemetry = NavTelemetry(
      streetName = "Le Loi",
      bearingDeg = 90f,
      vectorRoads = projected,
    )
    val full = HudPacketCodec.buildWatchPayload(
      telemetry = telemetry,
      settings = HudSettings(),
      includeRoads = true,
    )
    val delta = HudPacketCodec.buildWatchPayload(
      telemetry = telemetry,
      settings = HudSettings(),
      includeRoads = false,
    )

    assertEquals(0, delta.segmentCount)
    assertTrue("Delta packet should omit 'rd'", !delta.payload.containsKey("rd"))
    assertTrue("Delta packet should keep 'pm'", delta.payload.containsKey("pm"))
    assertTrue(
      "Delta packet (${delta.estimatedBytes}B) should be smaller than full (${full.estimatedBytes}B)",
      delta.estimatedBytes < full.estimatedBytes && delta.estimatedBytes <= 230,
    )
  }

  @Test
  fun `only forward path ahead of vehicle is primary and behind vehicle stays grey`() {
    val roads =
      SimulatedRoadGenerator.buildScenarioRoads(SimScenario.URBAN_RIGHT, 10.7745, 106.7034, 100)
    val projected = VectorMapProjector.projectRoadsHeadingUp(roads, 10.7745, 106.7034, 0f, 200)
    val primarySegs = projected.filter { it.isPrimary }
    val behindSegs = projected.filter { it.y1 > 166 || it.y2 > 166 }

    assertTrue("Forward route must have primary segments", primarySegs.isNotEmpty())
    assertTrue("Every primary segment must stay ahead of or at vehicle (y <= 165)", primarySegs.all { it.y1 <= 165 && it.y2 <= 165 })
    assertTrue("Road behind vehicle should exist as secondary grey", behindSegs.isNotEmpty() && behindSegs.none { it.isPrimary })
  }

  @Test
  fun `overpass primary highway unrelated to turn stays grey while maneuver guidance highlights turn`() {
    // Distant primary highway 120m east should NOT be highlighted cyan as the route
    val distantPrimary =
      RoadPolyline(
        points = listOf(GeoPoint(10.7735, 106.7045), GeoPoint(10.7760, 106.7045)),
        highwayType = "primary",
        name = "Xa Lo Ha Noi",
      )
    val projected =
      VectorMapProjector.projectRoadsHeadingUp(
        roads = listOf(distantPrimary),
        centerLat = 10.7745,
        centerLon = 106.7034,
        bearingDeg = 0f,
        radiusMeters = 200,
        maneuver = ManeuverType.LEFT,
        distanceToTurnMeters = 80,
        targetStreetName = "Nguyen Hue",
        includeFallbackGuidance = true,
      )

    val primary = projected.filter { it.isPrimary }
    val secondary = projected.filter { !it.isPrimary }
    assertTrue("Unrelated primary highway should remain secondary grey", secondary.isNotEmpty())
    assertTrue("Live guidance should highlight left turn path", primary.any { it.x2 < 120 })
  }

  @Test
  fun `delta packet without roads or unchanged settings stays ultra compact`() {
    val roads =
      SimulatedRoadGenerator.buildScenarioRoads(SimScenario.URBAN_RIGHT, 10.7745, 106.7034, 120)
    val projected = VectorMapProjector.projectRoadsHeadingUp(roads, 10.7745, 106.7034, 0f, 200)
    val telemetry = NavTelemetry(
      streetName = "Le Loi",
      bearingDeg = 90f,
      vectorRoads = projected,
    )
    val ultraDelta = HudPacketCodec.buildWatchPayload(
      telemetry = telemetry,
      settings = HudSettings(),
      includeRoads = false,
      includeSettings = false,
    )

    assertTrue("Ultra-delta must omit 'hs'", !ultraDelta.payload.containsKey("hs"))
    assertTrue("Ultra-delta must omit 'rd'", !ultraDelta.payload.containsKey("rd"))
    assertTrue(
      "Ultra-delta (${ultraDelta.estimatedBytes}B) should stay <= 135B",
      ultraDelta.estimatedBytes <= 135,
    )
  }

  @Test
  fun `cross street intersection highlights only guided right branch and keeps opposite side and straight past turn grey`() {
    val centerLat = 10.7745
    val centerLon = 106.7034
    val mPerLat = 111320.0
    val mPerLon = 111320.0 * kotlin.math.cos(Math.toRadians(centerLat))

    fun pt(eastM: Double, northM: Double) =
      GeoPoint(centerLat + northM / mPerLat, centerLon + eastM / mPerLon)

    // Approach street running straight north (-60m .. +180m)
    val avenue = RoadPolyline(listOf(pt(0.0, -60.0), pt(0.0, 180.0)), "secondary", "Le Loi")
    // Cross street running both west (-140m) and east (+140m) at +80m ahead
    val crossStreet = RoadPolyline(listOf(pt(-140.0, 80.0), pt(140.0, 80.0)), "tertiary", "Nguyen Hue")

    val projected = VectorMapProjector.projectRoadsHeadingUp(
      roads = listOf(avenue, crossStreet),
      centerLat = centerLat,
      centerLon = centerLon,
      bearingDeg = 0f,
      radiusMeters = 200,
      maneuver = ManeuverType.RIGHT,
      distanceToTurnMeters = 80,
      targetStreetName = "Nguyen Hue",
      includeFallbackGuidance = true,
    )

    val primary = projected.filter { it.isPrimary }
    val secondary = projected.filter { !it.isPrimary }

    assertTrue("Must highlight approach and right turn branch", primary.isNotEmpty())
    assertTrue("No primary segment may go to the left side of the intersection", primary.all { it.x1 >= 118 && it.x2 >= 118 })
    assertTrue("Behind-vehicle, straight-past-turn, and left cross-street must stay grey", secondary.any { it.x1 < 115 || it.x2 < 115 })
  }

  @Test
  fun `ramer douglas peucker simplifies collinear points`() {
    val line = listOf(0.0 to 0.0, 50.0 to 0.5, 100.0 to 0.0)
    val simplified = VectorMapProjector.ramerDouglasPeucker(line, 5.0)
    assertEquals(2, simplified.size)
  }

  @Test
  fun `night mode evaluator triggers on 18_00 to 06_00 schedule and preserves daytime`() {
    val hcmZone = ZoneId.of("Asia/Ho_Chi_Minh")
    val settings = HudSettings(autoNightEnabled = true, autoNightTrigger = AutoNightTrigger.SCHEDULE_18_06)

    val nightTime = ZonedDateTime.of(2025, 6, 21, 21, 0, 0, 0, hcmZone).toInstant().toEpochMilli()
    val earlyMorning = ZonedDateTime.of(2025, 6, 21, 5, 30, 0, 0, hcmZone).toInstant().toEpochMilli()
    val noonTime = ZonedDateTime.of(2025, 6, 21, 12, 0, 0, 0, hcmZone).toInstant().toEpochMilli()

    assertTrue(NightModeEvaluator.evaluate(settings, 10.7745, 106.7034, nightTime, hcmZone).isNightActive)
    assertTrue(NightModeEvaluator.evaluate(settings, 10.7745, 106.7034, earlyMorning, hcmZone).isNightActive)
    assertFalse(NightModeEvaluator.evaluate(settings, 10.7745, 106.7034, noonTime, hcmZone).isNightActive)
  }

  @Test
  fun `night mode evaluator calculates GPS sunset sunrise and falls back cleanly when GPS missing`() {
    val hcmZone = ZoneId.of("Asia/Ho_Chi_Minh")
    val settings = HudSettings(
      autoNightEnabled = true,
      autoNightTrigger = AutoNightTrigger.SOLAR_GPS,
      themeMode = ThemeMode.LIGHT,
      colorTheme = WatchColorTheme.DAYLIGHT_WHITE,
    )

    val nightMillis = ZonedDateTime.of(2025, 6, 21, 20, 30, 0, 0, hcmZone).toInstant().toEpochMilli()
    val middayMillis = ZonedDateTime.of(2025, 6, 21, 12, 0, 0, 0, hcmZone).toInstant().toEpochMilli()

    val hcmNight = NightModeEvaluator.evaluate(settings, 10.7745, 106.7034, nightMillis, hcmZone)
    assertTrue("Expected GPS solar calculation active", hcmNight.usingGpsSolar)
    assertTrue("20:30 in HCM should be night", hcmNight.isNightActive)
    assertTrue("Sunrise should start around 05:xx", hcmNight.sunriseLabel.startsWith("05:"))
    assertTrue("Sunset should start around 18:xx", hcmNight.sunsetLabel.startsWith("18:"))

    val hcmDay = NightModeEvaluator.evaluate(settings, 10.7745, 106.7034, middayMillis, hcmZone)
    assertFalse("12:00 in HCM should be daylight", hcmDay.isNightActive)

    val noGpsFallback = NightModeEvaluator.evaluate(settings, 0.0, 0.0, nightMillis, hcmZone)
    assertFalse("Missing GPS (0,0) should fall back to schedule", noGpsFallback.usingGpsSolar)
    assertTrue("20:30 should still activate night via 18:00-06:00 fallback", noGpsFallback.isNightActive)
    assertEquals("18:00", noGpsFallback.sunsetLabel)
    assertEquals("06:00", noGpsFallback.sunriseLabel)

    // Verify effectiveSettings + packet encoding
    val effective = NightModeEvaluator.effectiveSettings(settings, hcmNight)
    assertEquals(ThemeMode.DARK, effective.themeMode)
    assertEquals(WatchColorTheme.NIGHT_ULTRA_MIP, effective.colorTheme)

    val payload = HudPacketCodec.buildWatchPayload(
      telemetry = NavTelemetry(streetName = "Le Loi"),
      settings = effective,
      includeRoads = false,
      includeSettings = true,
    )
    assertEquals(WatchColorTheme.NIGHT_ULTRA_MIP.id, payload.payload["ct"])
    assertEquals(1, payload.payload["nm"])
  }
}
