package com.example

import com.example.data.network.SimulatedRoadGenerator
import com.example.data.network.VectorMapProjector
import com.example.domain.model.HudSettings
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
    val telemetry = NavTelemetry(streetName = "Đường Nguyễn Huệ", vectorRoads = projected)
    val encoded =
      HudPacketCodec.buildWatchPayload(telemetry, HudSettings(stripVietnameseAccents = true))

    assertTrue("Packet bytes (${encoded.estimatedBytes}) must be < 400", encoded.estimatedBytes < 400)
    assertTrue("Segment count (${encoded.segmentCount}) must be <= 18", encoded.segmentCount <= 18)
    assertTrue("Projected roads should not be empty", projected.isNotEmpty())
    assertEquals("Duong Nguyen Hue", encoded.payload["st"])
    assertEquals("Duong Nguyen Hue", VietnameseTextUtils.stripAccents("Đường Nguyễn Huệ"))
  }

  @Test
  fun `ramer douglas peucker simplifies collinear points`() {
    val line = listOf(0.0 to 0.0, 50.0 to 0.5, 100.0 to 0.0)
    val simplified = VectorMapProjector.ramerDouglasPeucker(line, 5.0)
    assertEquals(2, simplified.size)
  }
}
