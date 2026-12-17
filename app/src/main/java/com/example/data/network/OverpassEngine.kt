package com.example.data.network

import com.example.domain.model.ManeuverType
import com.example.domain.model.SimScenario
import com.example.domain.model.VectorSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

data class GeoPoint(val lat: Double, val lon: Double)

data class RoadPolyline(
  val points: List<GeoPoint>,
  val highwayType: String = "residential",
)

object VectorMapProjector {
  private const val WATCH_SIZE = 240f
  private const val VEHICLE_X = 120f
  private const val VEHICLE_Y = 165f
  private const val EARTH_RADIUS_M = 6371000.0
  private const val RDP_EPSILON_METERS = 5.0

  // Cohen-Sutherland outcode bits
  private const val INSIDE = 0
  private const val LEFT = 1
  private const val RIGHT = 2
  private const val BOTTOM = 4
  private const val TOP = 8

  fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a =
      sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
    return 2.0 * EARTH_RADIUS_M * atan2(sqrt(a), sqrt(1.0 - a))
  }

  /**
   * Projects nearby geographic road polylines into 240x240 watch pixel segments using:
   * 1) Local East-North meter conversion
   * 2) Ramer-Douglas-Peucker simplification (5m tolerance)
   * 3) Heading-Up rotation around vehicle (120, 165)
   * 4) Cohen-Sutherland clipping & circular radius filtering
   * 5) Nearest 18-segment cap for <400-byte BLE transfer
   */
  fun projectRoadsHeadingUp(
    roads: List<RoadPolyline>,
    centerLat: Double,
    centerLon: Double,
    bearingDeg: Float,
    radiusMeters: Int,
    maxSegments: Int = 18,
  ): List<VectorSegment> {
    if (roads.isEmpty()) return emptyList()

    val safeRadius = radiusMeters.coerceIn(100, 300).toFloat()
    // 145px ahead of vehicle (165 -> 20) represents safeRadius meters
    val pxPerMeter = 145f / safeRadius
    val headingRad = Math.toRadians(bearingDeg.toDouble())
    val cosH = cos(headingRad)
    val sinH = sin(headingRad)
    val cosLat = cos(Math.toRadians(centerLat))

    val candidates = mutableListOf<Pair<Float, VectorSegment>>()

    for (road in roads) {
      if (road.points.size < 2) continue
      val localMeters =
        road.points.map { pt ->
          val east = Math.toRadians(pt.lon - centerLon) * EARTH_RADIUS_M * cosLat
          val north = Math.toRadians(pt.lat - centerLat) * EARTH_RADIUS_M
          east to north
        }

      val simplified = ramerDouglasPeucker(localMeters, RDP_EPSILON_METERS)
      if (simplified.size < 2) continue

      val isPrimaryRoad =
        road.highwayType == "route" || road.highwayType in setOf("primary", "trunk")

      for (i in 0 until simplified.lastIndex) {
        val (e1, n1) = simplified[i]
        val (e2, n2) = simplified[i + 1]

        // Rotate clockwise by -bearing so heading points straight up (negative Y in canvas)
        val rx1 = (e1 * cosH - n1 * sinH).toFloat()
        val ry1 = (e1 * sinH + n1 * cosH).toFloat()
        val rx2 = (e2 * cosH - n2 * sinH).toFloat()
        val ry2 = (e2 * sinH + n2 * cosH).toFloat()

        val sx1 = VEHICLE_X + rx1 * pxPerMeter
        val sy1 = VEHICLE_Y - ry1 * pxPerMeter
        val sx2 = VEHICLE_X + rx2 * pxPerMeter
        val sy2 = VEHICLE_Y - ry2 * pxPerMeter

        val clipped = clipLineToRect(sx1, sy1, sx2, sy2, 6f, 6f, WATCH_SIZE - 6f, WATCH_SIZE - 6f)
        if (clipped != null) {
          val (cx1, cy1, cx2, cy2) = clipped
          val segLen = hypot(cx2 - cx1, cy2 - cy1)
          if (segLen >= 3f) {
            val midX = (cx1 + cx2) * 0.5f
            val midY = (cy1 + cy2) * 0.5f
            // Prioritize primary routes and segments closest to the vehicle
            val distToVehicle = hypot(midX - VEHICLE_X, midY - VEHICLE_Y)
            val priorityScore = if (isPrimaryRoad) distToVehicle * 0.5f else distToVehicle + 150f
            candidates.add(
              priorityScore to
                VectorSegment(
                  x1 = cx1.toInt().coerceIn(0, 240),
                  y1 = cy1.toInt().coerceIn(0, 240),
                  x2 = cx2.toInt().coerceIn(0, 240),
                  y2 = cy2.toInt().coerceIn(0, 240),
                  isPrimary = isPrimaryRoad,
                )
            )
          }
        }
      }
    }

    return candidates
      .sortedBy { it.first }
      .take(maxSegments)
      .map { it.second }
  }

  fun ramerDouglasPeucker(
    points: List<Pair<Double, Double>>,
    epsilon: Double,
  ): List<Pair<Double, Double>> {
    if (points.size < 3) return points
    var maxDist = 0.0
    var index = 0
    val start = points.first()
    val end = points.last()

    for (i in 1 until points.lastIndex) {
      val d = perpendicularDistance(points[i], start, end)
      if (d > maxDist) {
        maxDist = d
        index = i
      }
    }

    return if (maxDist > epsilon) {
      val left = ramerDouglasPeucker(points.subList(0, index + 1), epsilon)
      val right = ramerDouglasPeucker(points.subList(index, points.size), epsilon)
      left.dropLast(1) + right
    } else {
      listOf(start, end)
    }
  }

  private fun perpendicularDistance(
    p: Pair<Double, Double>,
    a: Pair<Double, Double>,
    b: Pair<Double, Double>,
  ): Double {
    val dx = b.first - a.first
    val dy = b.second - a.second
    if (dx == 0.0 && dy == 0.0) {
      return hypot(p.first - a.first, p.second - a.second)
    }
    val num = abs(dy * p.first - dx * p.second + b.first * a.second - b.second * a.first)
    val den = hypot(dx, dy)
    return num / den
  }

  private fun computeOutCode(x: Float, y: Float, xMin: Float, yMin: Float, xMax: Float, yMax: Float): Int {
    var code = INSIDE
    if (x < xMin) code = code or LEFT else if (x > xMax) code = code or RIGHT
    if (y < yMin) code = code or TOP else if (y > yMax) code = code or BOTTOM
    return code
  }

  private fun clipLineToRect(
    x0In: Float,
    y0In: Float,
    x1In: Float,
    y1In: Float,
    xMin: Float,
    yMin: Float,
    xMax: Float,
    yMax: Float,
  ): FloatArray? {
    var x0 = x0In
    var y0 = y0In
    var x1 = x1In
    var y1 = y1In
    var out0 = computeOutCode(x0, y0, xMin, yMin, xMax, yMax)
    var out1 = computeOutCode(x1, y1, xMin, yMin, xMax, yMax)

    while (true) {
      if ((out0 or out1) == 0) {
        return floatArrayOf(x0, y0, x1, y1)
      } else if ((out0 and out1) != 0) {
        return null
      } else {
        val out = if (out0 != 0) out0 else out1
        var x = 0f
        var y = 0f
        when {
          (out and BOTTOM) != 0 -> {
            x = x0 + (x1 - x0) * (yMax - y0) / (y1 - y0)
            y = yMax
          }
          (out and TOP) != 0 -> {
            x = x0 + (x1 - x0) * (yMin - y0) / (y1 - y0)
            y = yMin
          }
          (out and RIGHT) != 0 -> {
            y = y0 + (y1 - y0) * (xMax - x0) / (x1 - x0)
            x = xMax
          }
          (out and LEFT) != 0 -> {
            y = y0 + (y1 - y0) * (xMin - x0) / (x1 - x0)
            x = xMin
          }
        }
        if (out == out0) {
          x0 = x
          y0 = y
          out0 = computeOutCode(x0, y0, xMin, yMin, xMax, yMax)
        } else {
          x1 = x
          y1 = y
          out1 = computeOutCode(x1, y1, xMin, yMin, xMax, yMax)
        }
      }
    }
  }
}

class OverpassEngine {
  private val client =
    OkHttpClient.Builder()
      .connectTimeout(4, TimeUnit.SECONDS)
      .readTimeout(6, TimeUnit.SECONDS)
      .build()

  private val endpoints =
    listOf(
      "https://overpass-api.de/api/interpreter",
      "https://overpass.kumi.systems/api/interpreter",
    )

  @Volatile private var cachedLat: Double? = null
  @Volatile private var cachedLon: Double? = null
  @Volatile private var cachedRoads: List<RoadPolyline> = emptyList()
  @Volatile private var lastFetchMs: Long = 0L
  @Volatile private var lastFailureMs: Long = 0L
  @Volatile private var preferredEndpointIdx: Int = 0
  private val isFetching = java.util.concurrent.atomic.AtomicBoolean(false)

  fun getCachedRoadsSnapshot(): List<RoadPolyline> = cachedRoads

  fun needsRefresh(lat: Double, lon: Double): Boolean {
    val now = System.currentTimeMillis()
    if (now - lastFailureMs < 12_000L) return false
    val prevLat = cachedLat
    val prevLon = cachedLon
    if (prevLat == null || prevLon == null || cachedRoads.isEmpty()) return true
    val moved = VectorMapProjector.distanceMeters(prevLat, prevLon, lat, lon)
    return moved >= 220.0 || (now - lastFetchMs) >= 120_000L
  }

  suspend fun getRoadsNear(
    lat: Double,
    lon: Double,
    fetchRadiusMeters: Int = 480,
  ): Result<List<RoadPolyline>> =
    withContext(Dispatchers.IO) {
      if (!needsRefresh(lat, lon)) {
        return@withContext Result.success(cachedRoads)
      }
      if (!isFetching.compareAndSet(false, true)) {
        return@withContext Result.success(cachedRoads)
      }

      try {
        val query =
          """
          [out:json][timeout:6];
          way["highway"~"^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|cycleway|service)$"](around:$fetchRadiusMeters,$lat,$lon);
          out geom;
          """.trimIndent()

        var lastError: Throwable? = null
        val startIdx = preferredEndpointIdx
        for (offset in endpoints.indices) {
          val idx = (startIdx + offset) % endpoints.size
          val endpoint = endpoints[idx]
          try {
            val body = "data=$query".toRequestBody("application/x-www-form-urlencoded".toMediaType())
            val request =
              Request.Builder()
                .url(endpoint)
                .post(body)
                .header("User-Agent", "FenixHudEbikeCompanion/1.1")
                .build()

            client.newCall(request).execute().use { resp ->
              if (!resp.isSuccessful) {
                throw IllegalStateException("Overpass HTTP ${resp.code}")
              }
              val raw = resp.body?.string().orEmpty()
              val parsed = parseOverpassJson(raw)
              cachedLat = lat
              cachedLon = lon
              cachedRoads = parsed
              lastFetchMs = System.currentTimeMillis()
              preferredEndpointIdx = idx
              return@withContext Result.success(parsed)
            }
          } catch (t: Throwable) {
            lastError = t
          }
        }
        lastFailureMs = System.currentTimeMillis()
        if (cachedRoads.isNotEmpty()) {
          Result.success(cachedRoads)
        } else {
          Result.failure(lastError ?: IllegalStateException("Overpass request failed"))
        }
      } finally {
        isFetching.set(false)
      }
    }

  private fun parseOverpassJson(jsonStr: String): List<RoadPolyline> {
    if (jsonStr.isBlank()) return emptyList()
    val root = JSONObject(jsonStr)
    val elements = root.optJSONArray("elements") ?: return emptyList()
    val list = ArrayList<RoadPolyline>(elements.length())
    for (i in 0 until elements.length()) {
      val elem = elements.optJSONObject(i) ?: continue
      if (elem.optString("type") != "way") continue
      val geom = elem.optJSONArray("geometry") ?: continue
      val tags = elem.optJSONObject("tags")
      val highway = tags?.optString("highway", "residential") ?: "residential"
      val pts = ArrayList<GeoPoint>(geom.length())
      for (j in 0 until geom.length()) {
        val node = geom.optJSONObject(j) ?: continue
        pts.add(GeoPoint(node.optDouble("lat"), node.optDouble("lon")))
      }
      if (pts.size >= 2) {
        list.add(RoadPolyline(pts, highway))
      }
    }
    return list
  }
}

object SimulatedRoadGenerator {
  private const val METERS_PER_LAT = 111320.0

  private fun offsetGeo(lat: Double, lon: Double, eastM: Double, northM: Double): GeoPoint {
    val dLat = northM / METERS_PER_LAT
    val dLon = eastM / (METERS_PER_LAT * cos(Math.toRadians(lat)))
    return GeoPoint(lat + dLat, lon + dLon)
  }

  fun buildScenarioRoads(
    scenario: SimScenario,
    centerLat: Double,
    centerLon: Double,
    distanceToTurnMeters: Int,
  ): List<RoadPolyline> {
    val d = distanceToTurnMeters.coerceIn(15, 320).toDouble()
    return when (scenario) {
      SimScenario.URBAN_RIGHT -> listOf(
        // Main avenue going north then turning right at d meters
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, 0.0, -90.0),
            offsetGeo(centerLat, centerLon, 0.0, d),
            offsetGeo(centerLat, centerLon, 180.0, d),
          ),
          "route",
        ),
        // Continuation straight north past intersection
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, 0.0, d),
            offsetGeo(centerLat, centerLon, 0.0, d + 160.0),
          ),
          "secondary",
        ),
        // Left cross-street at intersection
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, -160.0, d),
            offsetGeo(centerLat, centerLon, 0.0, d),
          ),
          "residential",
        ),
        // Parallel side lane & earlier cross-alley
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, -85.0, -60.0),
            offsetGeo(centerLat, centerLon, -85.0, d + 120.0),
          ),
          "residential",
        ),
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, -110.0, 25.0),
            offsetGeo(centerLat, centerLon, 110.0, 25.0),
          ),
          "residential",
        ),
      )

      SimScenario.HIGHWAY_STRAIGHT -> listOf(
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, 0.0, -100.0),
            offsetGeo(centerLat, centerLon, 6.0, 80.0),
            offsetGeo(centerLat, centerLon, 18.0, 280.0),
          ),
          "route",
        ),
        // Exit ramp right
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, 6.0, 80.0),
            offsetGeo(centerLat, centerLon, 65.0, 145.0),
            offsetGeo(centerLat, centerLon, 140.0, 175.0),
          ),
          "tertiary",
        ),
        // Parallel service road
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, -45.0, -80.0),
            offsetGeo(centerLat, centerLon, -40.0, 240.0),
          ),
          "residential",
        ),
      )

      SimScenario.ROUNDABOUT -> {
        val cy = d
        val r = 28.0
        val circlePts = (0..12).map { idx ->
          val a = (idx / 12.0) * 2.0 * PI
          offsetGeo(centerLat, centerLon, cos(a) * r, cy + sin(a) * r)
        }
        listOf(
          RoadPolyline(circlePts, "route"),
          // Approach south
          RoadPolyline(
            listOf(
              offsetGeo(centerLat, centerLon, 0.0, -80.0),
              offsetGeo(centerLat, centerLon, 0.0, cy - r),
            ),
            "route",
          ),
          // Exit east (2nd exit)
          RoadPolyline(
            listOf(
              offsetGeo(centerLat, centerLon, r, cy),
              offsetGeo(centerLat, centerLon, 170.0, cy),
            ),
            "primary",
          ),
          // Exit north & west
          RoadPolyline(
            listOf(
              offsetGeo(centerLat, centerLon, 0.0, cy + r),
              offsetGeo(centerLat, centerLon, 0.0, cy + 160.0),
            ),
            "secondary",
          ),
          RoadPolyline(
            listOf(
              offsetGeo(centerLat, centerLon, -r, cy),
              offsetGeo(centerLat, centerLon, -160.0, cy),
            ),
            "residential",
          ),
        )
      }

      SimScenario.ARRIVED -> listOf(
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, 0.0, -90.0),
            offsetGeo(centerLat, centerLon, 0.0, 18.0),
          ),
          "route",
        ),
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, -130.0, 18.0),
            offsetGeo(centerLat, centerLon, 130.0, 18.0),
          ),
          "residential",
        ),
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, 45.0, -70.0),
            offsetGeo(centerLat, centerLon, 45.0, 130.0),
          ),
          "residential",
        ),
      )
    }
  }

  fun scenarioBaseTelemetry(
    scenario: SimScenario,
    zoomRadiusMeters: Int,
  ): Pair<ManeuverType, Int> =
    when (scenario) {
      SimScenario.URBAN_RIGHT -> ManeuverType.RIGHT to 110
      SimScenario.HIGHWAY_STRAIGHT -> ManeuverType.STRAIGHT to 420
      SimScenario.ROUNDABOUT -> ManeuverType.ROUNDABOUT to 75
      SimScenario.ARRIVED -> ManeuverType.DESTINATION to 15
    }
}
