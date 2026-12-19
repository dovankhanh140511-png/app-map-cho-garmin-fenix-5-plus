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

import com.example.domain.util.VietnameseTextUtils

data class GeoPoint(val lat: Double, val lon: Double)

data class RoadPolyline(
  val points: List<GeoPoint>,
  val highwayType: String = "residential",
  val name: String = "",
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
   * 4) Cohen-Sutherland clipping & forward-only primary route highlighting
   * 5) Nearest 18-segment cap for <400-byte BLE transfer
   */
  fun projectRoadsHeadingUp(
    roads: List<RoadPolyline>,
    centerLat: Double,
    centerLon: Double,
    bearingDeg: Float,
    radiusMeters: Int,
    maxSegments: Int = 18,
    maneuver: ManeuverType = ManeuverType.STRAIGHT,
    distanceToTurnMeters: Int = 120,
    targetStreetName: String = "",
    includeFallbackGuidance: Boolean = false,
  ): List<VectorSegment> {
    val safeRadius = radiusMeters.coerceIn(100, 300).toFloat()
    // 145px ahead of vehicle (165 -> 20) represents safeRadius meters
    val pxPerMeter = 145f / safeRadius
    val headingRad = Math.toRadians(bearingDeg.toDouble())
    val cosH = cos(headingRad)
    val sinH = sin(headingRad)
    val cosLat = cos(Math.toRadians(centerLat))

    val hasExplicitRoute = roads.any { it.highwayType == "route" }
    val normalizedTargetStreet = normalizeStreetToken(targetStreetName)

    val primaryCandidates = mutableListOf<Pair<Float, VectorSegment>>()
    val secondaryCandidates = mutableListOf<Pair<Float, VectorSegment>>()
    var matchedOsmTurnLeg = false
    var matchedOsmApproachLeg = false

    val turnDistPx = (distanceToTurnMeters.coerceAtLeast(10) * pxPerMeter).coerceIn(16f, 145f)
    val turnY = (VEHICLE_Y - turnDistPx).coerceIn(22f, VEHICLE_Y - 12f)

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

      val isExplicitRoute = road.highwayType == "route"
      val roadNameToken = normalizeStreetToken(road.name)
      val matchesTargetStreet =
        !isExplicitRoute &&
          normalizedTargetStreet.length >= 3 &&
          roadNameToken.length >= 3 &&
          (roadNameToken.contains(normalizedTargetStreet) ||
            normalizedTargetStreet.contains(roadNameToken))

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
          if (segLen < 3f) continue

          if (isExplicitRoute) {
            // Color ONLY the portion ahead of the vehicle (y <= VEHICLE_Y); keep behind grey
            splitAtVehicleY(cx1, cy1, cx2, cy2).forEach { (fx1, fy1, fx2, fy2, isAhead) ->
              val subLen = hypot(fx2 - fx1, fy2 - fy1)
              if (subLen >= 3f) {
                val midX = (fx1 + fx2) * 0.5f
                val midY = (fy1 + fy2) * 0.5f
                val distToVehicle = hypot(midX - VEHICLE_X, midY - VEHICLE_Y)
                val seg =
                  VectorSegment(
                    x1 = fx1.toInt().coerceIn(0, 240),
                    y1 = fy1.toInt().coerceIn(0, 240),
                    x2 = fx2.toInt().coerceIn(0, 240),
                    y2 = fy2.toInt().coerceIn(0, 240),
                    isPrimary = isAhead,
                  )
                if (isAhead) primaryCandidates.add(distToVehicle to seg)
                else secondaryCandidates.add((distToVehicle + 60f) to seg)
              }
            }
          } else {
            val midX = (cx1 + cx2) * 0.5f
            val midY = (cy1 + cy2) * 0.5f
            val distToVehicle = hypot(midX - VEHICLE_X, midY - VEHICLE_Y)

            // Check if this OSM segment is either our forward approach road OR our matched turn road
            val distToPivot = pointToSegmentDistance(VEHICLE_X, VEHICLE_Y, cx1, cy1, cx2, cy2)
            val dx = abs(cx2 - cx1)
            val dy = abs(cy2 - cy1)
            val isAlignedForward = dy >= dx * 1.1f && distToPivot <= 20f && (cy1 < VEHICLE_Y || cy2 < VEHICLE_Y)
            val isMatchedTurn =
              matchesTargetStreet &&
                (cy1 <= VEHICLE_Y + 6f || cy2 <= VEHICLE_Y + 6f) &&
                matchesTurnDirection(cx1, cy1, cx2, cy2, turnY, maneuver)

            if (!hasExplicitRoute && includeFallbackGuidance && isAlignedForward) {
              // Highlight ONLY from vehicle forward up to turnY (leave continuation past turn grey)
              val maxAheadStopY =
                if (maneuver == ManeuverType.STRAIGHT || maneuver == ManeuverType.DESTINATION) 6f
                else turnY
              val forwardParts = splitAtHorizontalBounds(cx1, cy1, cx2, cy2, maxAheadStopY, VEHICLE_Y)
              if (forwardParts.isNotEmpty()) {
                matchedOsmApproachLeg = true
                for ((px1, py1, px2, py2, inActiveSpan) in forwardParts) {
                  if (hypot(px2 - px1, py2 - py1) < 3f) continue
                  val seg =
                    VectorSegment(
                      x1 = px1.toInt().coerceIn(0, 240),
                      y1 = py1.toInt().coerceIn(0, 240),
                      x2 = px2.toInt().coerceIn(0, 240),
                      y2 = py2.toInt().coerceIn(0, 240),
                      isPrimary = inActiveSpan,
                    )
                  if (inActiveSpan) primaryCandidates.add(distToPivot to seg)
                  else secondaryCandidates.add((distToVehicle + 40f) to seg)
                }
                continue
              }
            } else if (!hasExplicitRoute && includeFallbackGuidance && isMatchedTurn) {
              matchedOsmTurnLeg = true
              primaryCandidates.add(
                (distToVehicle * 0.5f) to
                  VectorSegment(
                    x1 = cx1.toInt().coerceIn(0, 240),
                    y1 = cy1.toInt().coerceIn(0, 240),
                    x2 = cx2.toInt().coerceIn(0, 240),
                    y2 = cy2.toInt().coerceIn(0, 240),
                    isPrimary = true,
                  )
              )
              continue
            }

            // Default: all surrounding Overpass streets stay secondary background grey
            secondaryCandidates.add(
              distToVehicle to
                VectorSegment(
                  x1 = cx1.toInt().coerceIn(0, 240),
                  y1 = cy1.toInt().coerceIn(0, 240),
                  x2 = cx2.toInt().coerceIn(0, 240),
                  y2 = cy2.toInt().coerceIn(0, 240),
                  isPrimary = false,
                )
            )
          }
        }
      }
    }

    // During live Google Maps navigation, guarantee an unmistakable primary route arrow/path ahead
    // if Overpass hasn't loaded yet or OSM road names/angles don't clearly resolve the turn leg.
    if (!hasExplicitRoute && includeFallbackGuidance) {
      val guidanceSegments =
        buildFallbackGuidanceRoute(
          maneuver = maneuver,
          distanceToTurnMeters = distanceToTurnMeters,
          pxPerMeter = pxPerMeter,
          includeApproach = !matchedOsmApproachLeg,
          includeTurnLeg = !matchedOsmTurnLeg,
        )
      guidanceSegments.forEachIndexed { idx, seg ->
        primaryCandidates.add((idx.toFloat()) to seg)
      }
    }

    val primaryOut =
      primaryCandidates
        .sortedBy { it.first }
        .take(maxSegments)
        .map { it.second }
    val remainingBudget = (maxSegments - primaryOut.size).coerceAtLeast(0)
    val secondaryOut =
      if (remainingBudget > 0) {
        secondaryCandidates
          .sortedBy { it.first }
          .take(remainingBudget)
          .map { it.second }
      } else {
        emptyList()
      }

    return secondaryOut + primaryOut
  }

  private data class SplitPiece(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val isActive: Boolean,
  )

  private fun splitAtVehicleY(x1: Float, y1: Float, x2: Float, y2: Float): List<SplitPiece> {
    val yBound = VEHICLE_Y
    val a1 = y1 <= yBound
    val a2 = y2 <= yBound
    if (a1 && a2) return listOf(SplitPiece(x1, y1, x2, y2, true))
    if (!a1 && !a2) return listOf(SplitPiece(x1, y1, x2, y2, false))
    val dy = y2 - y1
    if (abs(dy) < 0.001f) return listOf(SplitPiece(x1, y1, x2, y2, a1))
    val t = ((yBound - y1) / dy).coerceIn(0f, 1f)
    val ix = x1 + (x2 - x1) * t
    return listOf(
      SplitPiece(x1, y1, ix, yBound, a1),
      SplitPiece(ix, yBound, x2, y2, a2),
    )
  }

  private fun splitAtHorizontalBounds(
    x1: Float,
    y1: Float,
    x2: Float,
    y2: Float,
    minActiveY: Float,
    maxActiveY: Float,
  ): List<SplitPiece> {
    // Ensure y1 >= y2 (bottom-to-top) when splitting
    var ax = x1
    var ay = y1
    var bx = x2
    var by = y2
    if (ay < by) {
      ax = x2; ay = y2; bx = x1; by = y1
    }
    if (ay <= minActiveY || by >= maxActiveY) return emptyList()

    val out = mutableListOf<SplitPiece>()
    var curX = ax
    var curY = ay
    if (ay > maxActiveY) {
      val t = ((maxActiveY - ay) / (by - ay)).coerceIn(0f, 1f)
      val ix = ax + (bx - ax) * t
      out.add(SplitPiece(ax, ay, ix, maxActiveY, false))
      curX = ix
      curY = maxActiveY
    }
    if (by < minActiveY) {
      val t = ((minActiveY - curY) / (by - curY)).coerceIn(0f, 1f)
      val ix = curX + (bx - curX) * t
      out.add(SplitPiece(curX, curY, ix, minActiveY, true))
      out.add(SplitPiece(ix, minActiveY, bx, by, false))
    } else {
      out.add(SplitPiece(curX, curY, bx, by, true))
    }
    return out
  }

  private fun pointToSegmentDistance(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
    val dx = x2 - x1
    val dy = y2 - y1
    val lenSq = dx * dx + dy * dy
    if (lenSq < 0.001f) return hypot(px - x1, py - y1)
    val t = (((px - x1) * dx + (py - y1) * dy) / lenSq).coerceIn(0f, 1f)
    return hypot(px - (x1 + t * dx), py - (y1 + t * dy))
  }

  private fun matchesTurnDirection(
    x1: Float,
    y1: Float,
    x2: Float,
    y2: Float,
    turnY: Float,
    maneuver: ManeuverType,
  ): Boolean {
    val midY = (y1 + y2) * 0.5f
    if (abs(midY - turnY) > 55f && maneuver != ManeuverType.STRAIGHT) return false
    val maxX = maxOf(x1, x2)
    val minX = minOf(x1, x2)
    return when (maneuver) {
      ManeuverType.RIGHT, ManeuverType.SLIGHT_RIGHT -> maxX > VEHICLE_X + 10f
      ManeuverType.LEFT, ManeuverType.SLIGHT_LEFT -> minX < VEHICLE_X - 10f
      else -> true
    }
  }

  private fun normalizeStreetToken(name: String): String {
    val stripped = VietnameseTextUtils.stripAccents(name).lowercase().trim()
    return stripped
      .removePrefix("duong ")
      .removePrefix("pho ")
      .removePrefix("dai lo ")
      .removePrefix("hem ")
      .removePrefix("ngo ")
      .removePrefix("quoc lo ")
      .removePrefix("tinh lo ")
      .replace(Regex("[^a-z0-9 ]"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()
  }

  private fun buildFallbackGuidanceRoute(
    maneuver: ManeuverType,
    distanceToTurnMeters: Int,
    pxPerMeter: Float,
    includeApproach: Boolean,
    includeTurnLeg: Boolean,
  ): List<VectorSegment> {
    val rawTurnPx = distanceToTurnMeters.coerceIn(10, 260) * pxPerMeter
    // Keep turn corner inside the unobstructed visible map band (y = 78..146)
    val turnY = (VEHICLE_Y - rawTurnPx).coerceIn(78f, 146f)
    val out = mutableListOf<VectorSegment>()

    if (includeApproach) {
      val endY = if (maneuver == ManeuverType.STRAIGHT) 72f else turnY
      out.add(
        VectorSegment(
          x1 = VEHICLE_X.toInt(),
          y1 = VEHICLE_Y.toInt(),
          x2 = VEHICLE_X.toInt(),
          y2 = endY.toInt(),
          isPrimary = true,
        )
      )
    }

    if (!includeTurnLeg) return out

    when (maneuver) {
      ManeuverType.STRAIGHT -> {
        if (!includeApproach) {
          out.add(VectorSegment(120, turnY.toInt(), 120, 72, isPrimary = true))
        }
      }
      ManeuverType.RIGHT -> {
        out.add(VectorSegment(120, turnY.toInt(), 202, turnY.toInt(), isPrimary = true))
      }
      ManeuverType.LEFT -> {
        out.add(VectorSegment(120, turnY.toInt(), 38, turnY.toInt(), isPrimary = true))
      }
      ManeuverType.SLIGHT_RIGHT -> {
        out.add(VectorSegment(120, turnY.toInt(), 176, (turnY - 46f).coerceAtLeast(66f).toInt(), isPrimary = true))
      }
      ManeuverType.SLIGHT_LEFT -> {
        out.add(VectorSegment(120, turnY.toInt(), 64, (turnY - 46f).coerceAtLeast(66f).toInt(), isPrimary = true))
      }
      ManeuverType.U_TURN -> {
        val ty = turnY.toInt()
        out.add(VectorSegment(120, ty, 92, ty, isPrimary = true))
        out.add(VectorSegment(92, ty, 92, 160, isPrimary = true))
      }
      ManeuverType.ROUNDABOUT -> {
        val cy = turnY.toInt()
        val r = 14
        out.add(VectorSegment(120, cy + r, 120 + r, cy, isPrimary = true))
        out.add(VectorSegment(120 + r, cy, 198, cy, isPrimary = true))
      }
      ManeuverType.DESTINATION -> Unit
    }
    return out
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
      val roadName = tags?.optString("name", "") ?: ""
      val pts = ArrayList<GeoPoint>(geom.length())
      for (j in 0 until geom.length()) {
        val node = geom.optJSONObject(j) ?: continue
        pts.add(GeoPoint(node.optDouble("lat"), node.optDouble("lon")))
      }
      if (pts.size >= 2) {
        list.add(RoadPolyline(pts, highway, roadName))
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
