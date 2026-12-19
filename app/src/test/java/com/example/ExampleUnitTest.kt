package com.example

import com.example.data.network.GeoPoint
import com.example.data.network.RoadPolyline
import com.example.data.network.SimulatedRoadGenerator
import com.example.data.network.VectorMapProjector
import com.example.domain.model.HudSettings
import com.example.domain.model.ManeuverType
import com.example.domain.model.NavTelemetry
import com.example.domain.model.SimScenario
import com.example.domain.util.HudPacketCodec
import com.example.domain.util.VietnameseTextUtils
import org.junit.Assert.assertEquals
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
  fun `ramer douglas peucker simplifies collinear points`() {
    val line = listOf(0.0 to 0.0, 50.0 to 0.5, 100.0 to 0.0)
    val simplified = VectorMapProjector.ramerDouglasPeucker(line, 5.0)
    assertEquals(2, simplified.size)
  }
}
