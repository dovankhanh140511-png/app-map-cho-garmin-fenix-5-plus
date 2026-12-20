package com.example.data.network

import com.example.domain.model.ManeuverType
import com.example.domain.model.SimScenario
import com.example.domain.model.VectorSegment
import com.example.domain.util.VietnameseTextUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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
  val name: String = "",
)

object VectorMapProjector {
  private const val WATCH_SIZE = 240f
  private const val VEHICLE_X = 120f
  private const val VEHICLE_Y = 165f
  private const val EARTH_RADIUS_M = 6371000.0
  private const val RDP_EPSILON_METERS = 4.5

  // Cohen-Sutherland outcode bits
  private const val INSIDE = 0
  private const val LEFT = 1
  private const val RIGHT = 2
  private const val BOTTOM = 4
  private const val TOP = 8

  private data class ProjectedRawSeg(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val nameToken: String,
    val isExplicitRoute: Boolean,
    val distToVehicle: Float,
  )

  private data class CandidateBranch(
    val segIdx: Int,
    val fromStart: Boolean,
    val jx: Float,
    val jy: Float,
    val outAngleDeg: Float,
    val distToTurnY: Float,
    val nameMatchScore: Int,
    val angleScore: Float,
    val totalScore: Float,
  )

  fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a =
      sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
    return 2.0 * EARTH_RADIUS_M * atan2(sqrt(a), sqrt(1.0 - a))
  }

  /**
   * Projects ALL nearby geographic road polylines into 240x240 watch pixel segments using:
   * 1) Local East-North meter conversion & Ramer-Douglas-Peucker simplification
   * 2) Heading-Up rotation around vehicle (120, 165) & Cohen-Sutherland clipping
   * 3) Graph-based forward route tracing matching Google Maps maneuver + target street:
   *    ONLY the forward path & guided turn branch are highlighted primary; all other roads stay grey.
   * 4) Priority packing within 18-segment budget so surrounding intersections remain visible.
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
    val pxPerMeter = 145f / safeRadius
    val headingRad = Math.toRadians(bearingDeg.toDouble())
    val cosH = cos(headingRad)
    val sinH = sin(headingRad)
    val cosLat = cos(Math.toRadians(centerLat))

    val hasExplicitRoute = roads.any { it.highwayType == "route" }
    val normalizedTargetStreet = normalizeStreetToken(targetStreetName)

    val turnDistPx = (distanceToTurnMeters.coerceAtLeast(10) * pxPerMeter).coerceIn(18f, 145f)
    val turnY = (VEHICLE_Y - turnDistPx).coerceIn(22f, VEHICLE_Y - 12f)

    val primaryCandidates = mutableListOf<Pair<Float, VectorSegment>>()
    val secondaryCandidates = mutableListOf<Pair<Float, VectorSegment>>()
    val osmRawSegments = mutableListOf<ProjectedRawSeg>()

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

      for (i in 0 until simplified.lastIndex) {
        val (e1, n1) = simplified[i]
        val (e2, n2) = simplified[i + 1]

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
          if (segLen < 3.5f) continue

          val midX = (cx1 + cx2) * 0.5f
          val midY = (cy1 + cy2) * 0.5f
          val distToVehicle = hypot(midX - VEHICLE_X, midY - VEHICLE_Y)

          if (isExplicitRoute) {
            splitAtVehicleY(cx1, cy1, cx2, cy2).forEach { (fx1, fy1, fx2, fy2, isAhead) ->
              if (hypot(fx2 - fx1, fy2 - fy1) >= 3f) {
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
            osmRawSegments.add(
              ProjectedRawSeg(
                x1 = cx1,
                y1 = cy1,
                x2 = cx2,
                y2 = cy2,
                nameToken = roadNameToken,
                isExplicitRoute = false,
                distToVehicle = distToVehicle,
              )
            )
          }
        }
      }
    }

    var matchedOsmApproachLeg = false
    var matchedOsmTurnLeg = false

    if (!hasExplicitRoute && osmRawSegments.isNotEmpty()) {
      if (includeFallbackGuidance) {
        val traced =
          traceGuidedOsmPath(
            segments = osmRawSegments,
            maneuver = maneuver,
            turnY = turnY,
            normalizedTargetStreet = normalizedTargetStreet,
          )
        matchedOsmApproachLeg = traced.matchedApproach
        matchedOsmTurnLeg = traced.matchedTurn
        primaryCandidates.addAll(traced.primarySegments)
        secondaryCandidates.addAll(traced.secondarySegments)
      } else {
        for (seg in osmRawSegments) {
          secondaryCandidates.add(
            seg.distToVehicle to
              VectorSegment(
                x1 = seg.x1.toInt().coerceIn(0, 240),
                y1 = seg.y1.toInt().coerceIn(0, 240),
                x2 = seg.x2.toInt().coerceIn(0, 240),
                y2 = seg.y2.toInt().coerceIn(0, 240),
                isPrimary = false,
              )
          )
        }
      }
    }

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

      if (roads.isEmpty()) {
        val instantGrid = buildInstantIntersectionGrid(maneuver, distanceToTurnMeters, pxPerMeter)
        for ((prio, seg) in instantGrid) {
          secondaryCandidates.add(prio to seg)
        }
      }
    }

    // Reserve budget cleanly: max 6 primary segments so all surrounding streets (12+ segments) remain visible
    val maxPrimaryAllowed = (maxSegments / 3).coerceAtLeast(4).coerceAtMost(6)
    val primaryOut =
      primaryCandidates
        .sortedBy { it.first }
        .take(maxPrimaryAllowed)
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

  private data class TraceResult(
    val matchedApproach: Boolean,
    val matchedTurn: Boolean,
    val primarySegments: List<Pair<Float, VectorSegment>>,
    val secondarySegments: List<Pair<Float, VectorSegment>>,
  )

  private fun traceGuidedOsmPath(
    segments: List<ProjectedRawSeg>,
    maneuver: ManeuverType,
    turnY: Float,
    normalizedTargetStreet: String,
  ): TraceResult {
    val primaryOut = mutableListOf<Pair<Float, VectorSegment>>()
    val secondaryOut = mutableListOf<Pair<Float, VectorSegment>>()
    val consumedIndices = HashSet<Int>()

    // 1. Find the closest OSM segment aligned with the vehicle heading at (120, 165)
    var bestApproachIdx = -1
    var bestApproachScore = Float.MAX_VALUE
    for (idx in segments.indices) {
      val s = segments[idx]
      val pivotDist = pointToSegmentDistance(VEHICLE_X, VEHICLE_Y, s.x1, s.y1, s.x2, s.y2)
      if (pivotDist > 26f) continue
      val dx = abs(s.x2 - s.x1)
      val dy = abs(s.y2 - s.y1)
      if (dy < dx * 1.05f) continue // not aligned forward
      if (minOf(s.y1, s.y2) > VEHICLE_Y - 2f) continue
      val score = pivotDist + (dx / (dy + 1f)) * 8f
      if (score < bestApproachScore) {
        bestApproachScore = score
        bestApproachIdx = idx
      }
    }

    var matchedApproach = false
    var matchedTurn = false
    var junctionX = VEHICLE_X
    var junctionY = turnY
    var approachEndX = VEHICLE_X
    var approachEndY = VEHICLE_Y

    val maxAheadStopY =
      if (maneuver == ManeuverType.STRAIGHT || maneuver == ManeuverType.DESTINATION) 6f
      else turnY

    if (bestApproachIdx >= 0) {
      val approachSeg = segments[bestApproachIdx]
      val approachParts = splitAtHorizontalBounds(approachSeg.x1, approachSeg.y1, approachSeg.x2, approachSeg.y2, maxAheadStopY, VEHICLE_Y)
      if (approachParts.isNotEmpty()) {
        matchedApproach = true
        consumedIndices.add(bestApproachIdx)
        for ((px1, py1, px2, py2, active) in approachParts) {
          if (hypot(px2 - px1, py2 - py1) < 3f) continue
          val vSeg =
            VectorSegment(
              x1 = px1.toInt().coerceIn(0, 240),
              y1 = py1.toInt().coerceIn(0, 240),
              x2 = px2.toInt().coerceIn(0, 240),
              y2 = py2.toInt().coerceIn(0, 240),
              isPrimary = active,
            )
          if (active) {
            primaryOut.add(0.1f to vSeg)
            if (py2 <= py1 && py2 < approachEndY) {
              approachEndX = px2
              approachEndY = py2
            } else if (py1 < py2 && py1 < approachEndY) {
              approachEndX = px1
              approachEndY = py1
            }
          } else {
            secondaryOut.add((hypot((px1 + px2) * 0.5f - VEHICLE_X, (py1 + py2) * 0.5f - VEHICLE_Y) + 12f) to vSeg)
          }
        }
        if (approachEndY < VEHICLE_Y) {
          junctionX = approachEndX
          junctionY = approachEndY
        }
      }
    }

    // 2. If going straight or destination, continue tracing straight connected segments;
    //    if turning, pick the SINGLE best outgoing branch at the intersection matching maneuver angle & street name.
    if (maneuver == ManeuverType.STRAIGHT || maneuver == ManeuverType.DESTINATION) {
      if (matchedApproach) {
        var curX = approachEndX
        var curY = approachEndY
        repeat(2) {
          val nextIdx = findConnectedForwardEdge(segments, consumedIndices, curX, curY, targetAngleDeg = 0f, maxAngleDiff = 38f)
          if (nextIdx >= 0) {
            val nextSeg = segments[nextIdx]
            consumedIndices.add(nextIdx)
            val useStart = hypot(nextSeg.x1 - curX, nextSeg.y1 - curY) <= hypot(nextSeg.x2 - curX, nextSeg.y2 - curY)
            val sx = if (useStart) nextSeg.x1 else nextSeg.x2
            val sy = if (useStart) nextSeg.y1 else nextSeg.y2
            val ex = if (useStart) nextSeg.x2 else nextSeg.x1
            val ey = if (useStart) nextSeg.y2 else nextSeg.y1
            primaryOut.add(
              0.5f to
                VectorSegment(
                  x1 = sx.toInt().coerceIn(0, 240),
                  y1 = sy.toInt().coerceIn(0, 240),
                  x2 = ex.toInt().coerceIn(0, 240),
                  y2 = ey.toInt().coerceIn(0, 240),
                  isPrimary = true,
                )
            )
            curX = ex
            curY = ey
          }
        }
        matchedTurn = true
      }
    } else {
      val bestBranch =
        selectTurnBranch(
          segments = segments,
          consumedIndices = consumedIndices,
          junctionX = junctionX,
          junctionY = junctionY,
          turnY = turnY,
          maneuver = maneuver,
          normalizedTargetStreet = normalizedTargetStreet,
        )

      if (bestBranch != null) {
        matchedTurn = true
        val branchSeg = segments[bestBranch.segIdx]
        consumedIndices.add(bestBranch.segIdx)

        // Split branch cleanly at junction (jx, jy) if the street crosses through the intersection:
        // ONLY the half going in the maneuver direction becomes primary cyan; the opposite half stays grey!
        val sx = if (bestBranch.fromStart) branchSeg.x1 else branchSeg.x2
        val sy = if (bestBranch.fromStart) branchSeg.y1 else branchSeg.y2
        val ex = if (bestBranch.fromStart) branchSeg.x2 else branchSeg.x1
        val ey = if (bestBranch.fromStart) branchSeg.y2 else branchSeg.y1

        val distFromStartToJunc = hypot(bestBranch.jx - sx, bestBranch.jy - sy)
        val distToEndFromJunc = hypot(ex - bestBranch.jx, ey - bestBranch.jy)

        if (distFromStartToJunc >= 5f && distToEndFromJunc >= 5f) {
          // Intersection hits mid-segment: keep opposite side grey, color chosen side cyan!
          secondaryOut.add(
            8f to
              VectorSegment(
                x1 = sx.toInt().coerceIn(0, 240),
                y1 = sy.toInt().coerceIn(0, 240),
                x2 = bestBranch.jx.toInt().coerceIn(0, 240),
                y2 = bestBranch.jy.toInt().coerceIn(0, 240),
                isPrimary = false,
              )
          )
          primaryOut.add(
            1.0f to
              VectorSegment(
                x1 = bestBranch.jx.toInt().coerceIn(0, 240),
                y1 = bestBranch.jy.toInt().coerceIn(0, 240),
                x2 = ex.toInt().coerceIn(0, 240),
                y2 = ey.toInt().coerceIn(0, 240),
                isPrimary = true,
              )
          )
        } else {
          primaryOut.add(
            1.0f to
              VectorSegment(
                x1 = bestBranch.jx.toInt().coerceIn(0, 240),
                y1 = bestBranch.jy.toInt().coerceIn(0, 240),
                x2 = ex.toInt().coerceIn(0, 240),
                y2 = ey.toInt().coerceIn(0, 240),
                isPrimary = true,
              )
          )
        }

        // Follow 1 connected continuation segment along the same turn road
        val nextIdx =
          findConnectedForwardEdge(
            segments = segments,
            consumedIndices = consumedIndices,
            fromX = ex,
            fromY = ey,
            targetAngleDeg = bestBranch.outAngleDeg,
            maxAngleDiff = 45f,
          )
        if (nextIdx >= 0) {
          val cont = segments[nextIdx]
          consumedIndices.add(nextIdx)
          val useStart = hypot(cont.x1 - ex, cont.y1 - ey) <= hypot(cont.x2 - ex, cont.y2 - ey)
          val csx = if (useStart) cont.x1 else cont.x2
          val csy = if (useStart) cont.y1 else cont.y2
          val cex = if (useStart) cont.x2 else cont.x1
          val cey = if (useStart) cont.y2 else cont.y1
          primaryOut.add(
            1.5f to
              VectorSegment(
                x1 = csx.toInt().coerceIn(0, 240),
                y1 = csy.toInt().coerceIn(0, 240),
                x2 = cex.toInt().coerceIn(0, 240),
                y2 = cey.toInt().coerceIn(0, 240),
                isPrimary = true,
              )
          )
        }
      }
    }

    // All unconsumed OSM segments are kept as surrounding background roads (never colored!)
    for (idx in segments.indices) {
      if (idx in consumedIndices) continue
      val s = segments[idx]
      // Slightly prioritize longer continuous streets near vehicle over tiny 4px stubs
      val len = hypot(s.x2 - s.x1, s.y2 - s.y1)
      val prio = s.distToVehicle - (len.coerceAtMost(40f) * 0.2f)
      secondaryOut.add(
        prio to
          VectorSegment(
            x1 = s.x1.toInt().coerceIn(0, 240),
            y1 = s.y1.toInt().coerceIn(0, 240),
            x2 = s.x2.toInt().coerceIn(0, 240),
            y2 = s.y2.toInt().coerceIn(0, 240),
            isPrimary = false,
          )
      )
    }

    return TraceResult(
      matchedApproach = matchedApproach,
      matchedTurn = matchedTurn,
      primarySegments = primaryOut,
      secondarySegments = secondaryOut,
    )
  }

  private fun selectTurnBranch(
    segments: List<ProjectedRawSeg>,
    consumedIndices: Set<Int>,
    junctionX: Float,
    junctionY: Float,
    turnY: Float,
    maneuver: ManeuverType,
    normalizedTargetStreet: String,
  ): CandidateBranch? {
    val candidates = mutableListOf<CandidateBranch>()

    for (idx in segments.indices) {
      if (idx in consumedIndices) continue
      val s = segments[idx]

      // Project junction onto segment to handle both T-junctions and continuous 4-way cross-streets
      val proj = closestPointOnSegment(junctionX, junctionY, s.x1, s.y1, s.x2, s.y2)
      val distToJunc = hypot(proj.first - junctionX, proj.second - junctionY)
      val distToTurnBand = abs(proj.second - turnY)
      if (distToJunc > 26f && distToTurnBand > 32f) continue
      if (distToJunc > 48f) continue

      val nameBonus =
        if (normalizedTargetStreet.length >= 3 &&
          s.nameToken.length >= 3 &&
          (s.nameToken.contains(normalizedTargetStreet) || normalizedTargetStreet.contains(s.nameToken))
        ) 1 else 0

      // Evaluate both outgoing directions from the projection point (proj -> end2, proj -> end1)
      val dirs =
        listOf(
          Triple(true, s.x2 - proj.first, s.y2 - proj.second),
          Triple(false, s.x1 - proj.first, s.y1 - proj.second),
        )
      for ((fromStart, dx, dy) in dirs) {
        val len = hypot(dx, dy)
        if (len < 10f) continue
        // Heading-up angle in degrees: 0 = straight up, +90 = right, -90 = left, +-180 = down
        val angleDeg = Math.toDegrees(atan2(dx.toDouble(), (-dy).toDouble())).toFloat()
        val angleError = maneuverAngleError(maneuver, angleDeg) ?: continue

        val totalScore =
          angleError +
            (distToJunc * 1.6f) +
            (distToTurnBand * 0.7f) -
            (nameBonus * 45f)
        candidates.add(
          CandidateBranch(
            segIdx = idx,
            fromStart = fromStart,
            jx = proj.first,
            jy = proj.second,
            outAngleDeg = angleDeg,
            distToTurnY = distToTurnBand,
            nameMatchScore = nameBonus,
            angleScore = angleError,
            totalScore = totalScore,
          )
        )
      }
    }

    return candidates.minByOrNull { it.totalScore }
  }

  private fun maneuverAngleError(maneuver: ManeuverType, angleDeg: Float): Float? {
    return when (maneuver) {
      ManeuverType.RIGHT -> {
        if (angleDeg in 32f..148f) abs(angleDeg - 90f) else null
      }
      ManeuverType.SLIGHT_RIGHT -> {
        if (angleDeg in 12f..82f) abs(angleDeg - 42f) else null
      }
      ManeuverType.LEFT -> {
        if (angleDeg in -148f..-32f) abs(angleDeg + 90f) else null
      }
      ManeuverType.SLIGHT_LEFT -> {
        if (angleDeg in -82f..-12f) abs(angleDeg + 42f) else null
      }
      ManeuverType.U_TURN -> {
        if (abs(angleDeg) >= 122f) 180f - abs(angleDeg) else null
      }
      ManeuverType.ROUNDABOUT -> {
        if (angleDeg in 20f..145f) abs(angleDeg - 75f) else null
      }
      else -> null
    }
  }

  private fun findConnectedForwardEdge(
    segments: List<ProjectedRawSeg>,
    consumedIndices: Set<Int>,
    fromX: Float,
    fromY: Float,
    targetAngleDeg: Float,
    maxAngleDiff: Float,
  ): Int {
    var bestIdx = -1
    var bestScore = Float.MAX_VALUE
    for (idx in segments.indices) {
      if (idx in consumedIndices) continue
      val s = segments[idx]
      val d1 = hypot(s.x1 - fromX, s.y1 - fromY)
      val d2 = hypot(s.x2 - fromX, s.y2 - fromY)
      val minD = minOf(d1, d2)
      if (minD > 16f) continue
      val dx = if (d1 <= d2) s.x2 - s.x1 else s.x1 - s.x2
      val dy = if (d1 <= d2) s.y2 - s.y1 else s.y1 - s.y2
      if (hypot(dx, dy) < 6f) continue
      val angle = Math.toDegrees(atan2(dx.toDouble(), (-dy).toDouble())).toFloat()
      val diff = abs(normalizeAngleDiff(angle - targetAngleDeg))
      if (diff <= maxAngleDiff) {
        val score = minD + diff * 0.5f
        if (score < bestScore) {
          bestScore = score
          bestIdx = idx
        }
      }
    }
    return bestIdx
  }

  private fun normalizeAngleDiff(deg: Float): Float {
    var d = deg % 360f
    if (d > 180f) d -= 360f
    if (d < -180f) d += 360f
    return d
  }

  private fun closestPointOnSegment(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Pair<Float, Float> {
    val dx = x2 - x1
    val dy = y2 - y1
    val lenSq = dx * dx + dy * dy
    if (lenSq < 0.001f) return x1 to y1
    val t = (((px - x1) * dx + (py - y1) * dy) / lenSq).coerceIn(0f, 1f)
    return (x1 + t * dx) to (y1 + t * dy)
  }

  private fun buildInstantIntersectionGrid(
    maneuver: ManeuverType,
    distanceToTurnMeters: Int,
    pxPerMeter: Float,
  ): List<Pair<Float, VectorSegment>> {
    val rawTurnPx = distanceToTurnMeters.coerceIn(10, 260) * pxPerMeter
    val turnY = (VEHICLE_Y - rawTurnPx).coerceIn(78f, 146f)
    val list = mutableListOf<Pair<Float, VectorSegment>>()

    // Continuation ahead past turn intersection
    list.add(10f to VectorSegment(120, turnY.toInt(), 120, 24, isPrimary = false))
    // Behind vehicle
    list.add(20f to VectorSegment(120, VEHICLE_Y.toInt(), 120, 224, isPrimary = false))

    when (maneuver) {
      ManeuverType.RIGHT, ManeuverType.SLIGHT_RIGHT -> {
        list.add(30f to VectorSegment(120, turnY.toInt(), 24, turnY.toInt(), isPrimary = false))
      }
      ManeuverType.LEFT, ManeuverType.SLIGHT_LEFT -> {
        list.add(30f to VectorSegment(120, turnY.toInt(), 216, turnY.toInt(), isPrimary = false))
      }
      else -> {
        list.add(30f to VectorSegment(24, turnY.toInt(), 216, turnY.toInt(), isPrimary = false))
      }
    }

    list.add(50f to VectorSegment(56, 36, 56, 212, isPrimary = false))
    list.add(50f to VectorSegment(184, 36, 184, 212, isPrimary = false))
    list.add(60f to VectorSegment(32, 195, 208, 195, isPrimary = false))

    return list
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
  companion object {
    private const val TILE_CACHE_FILE = "overpass_tiles_v1.json"
    private const val MAX_DISK_TILES = 8
    private const val TILE_TTL_MS = 7L * 24L * 3600L * 1000L
    private const val TILE_REUSE_RADIUS_M = 230.0
    private const val RAM_REFRESH_DISTANCE_M = 250.0
    private const val HEDGED_BACKUP_DELAY_MS = 850L
  }

  private data class CachedTile(
    val lat: Double,
    val lon: Double,
    val radiusMeters: Int,
    val timestampMs: Long,
    val roads: List<RoadPolyline>,
  )

  private val client =
    OkHttpClient.Builder()
      .connectTimeout(3, TimeUnit.SECONDS)
      .readTimeout(5, TimeUnit.SECONDS)
      .build()

  private val endpoints =
    listOf(
      "https://overpass-api.de/api/interpreter",
      "https://overpass.kumi.systems/api/interpreter",
      "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    )

  @Volatile private var cacheFile: File? = null
  @Volatile private var diskTilesLoaded = false
  private val diskTiles = mutableListOf<CachedTile>()
  private val cacheLock = Any()

  @Volatile private var cachedLat: Double? = null
  @Volatile private var cachedLon: Double? = null
  @Volatile private var cachedRoads: List<RoadPolyline> = emptyList()
  @Volatile private var lastFetchMs: Long = 0L
  @Volatile private var lastFailureMs: Long = 0L
  @Volatile private var preferredEndpointIdx: Int = 0
  private val isFetching = AtomicBoolean(false)

  fun initCache(filesDir: File) {
    cacheFile = File(filesDir, TILE_CACHE_FILE)
    loadDiskTilesIfNeeded()
  }

  fun getCachedRoadsSnapshot(): List<RoadPolyline> = cachedRoads

  fun tryHydrateFromDisk(lat: Double, lon: Double): List<RoadPolyline>? {
    loadDiskTilesIfNeeded()
    val now = System.currentTimeMillis()
    val hit =
      synchronized(cacheLock) {
        diskTiles
          .filter { now - it.timestampMs <= TILE_TTL_MS && it.roads.isNotEmpty() }
          .map { it to VectorMapProjector.distanceMeters(it.lat, it.lon, lat, lon) }
          .filter { (_, d) -> d <= TILE_REUSE_RADIUS_M }
          .minByOrNull { (_, d) -> d }
          ?.first
      } ?: return null

    cachedLat = hit.lat
    cachedLon = hit.lon
    cachedRoads = hit.roads
    lastFetchMs = hit.timestampMs
    return hit.roads
  }

  fun needsRefresh(lat: Double, lon: Double): Boolean {
    val now = System.currentTimeMillis()
    if (now - lastFailureMs < 4_000L) return false
    val prevLat = cachedLat
    val prevLon = cachedLon
    if (prevLat == null || prevLon == null || cachedRoads.isEmpty()) {
      if (tryHydrateFromDisk(lat, lon) != null) {
        return false
      }
      return true
    }
    val moved = VectorMapProjector.distanceMeters(prevLat, prevLon, lat, lon)
    return moved >= RAM_REFRESH_DISTANCE_M || (now - lastFetchMs) >= 180_000L
  }

  suspend fun getRoadsNear(
    lat: Double,
    lon: Double,
    fetchRadiusMeters: Int = 450,
  ): Result<List<RoadPolyline>> =
    withContext(Dispatchers.IO) {
      if (!needsRefresh(lat, lon)) {
        return@withContext Result.success(cachedRoads)
      }
      if (!isFetching.compareAndSet(false, true)) {
        return@withContext Result.success(cachedRoads)
      }

      try {
        val effectiveRadius = fetchRadiusMeters.coerceIn(320, 500)
        val query =
          """
          [out:json][timeout:5];
          way["highway"~"^(motorway|trunk|primary|secondary|tertiary|residential|unclassified|living_street)$"](around:$effectiveRadius,$lat,$lon);
          out geom;
          """.trimIndent()

        val result = fetchWithHedgedMirrors(query)
        result.fold(
          onSuccess = { (idx, parsed) ->
            val now = System.currentTimeMillis()
            cachedLat = lat
            cachedLon = lon
            cachedRoads = parsed
            lastFetchMs = now
            preferredEndpointIdx = idx
            saveTileToDisk(CachedTile(lat, lon, effectiveRadius, now, parsed))
            Result.success(parsed)
          },
          onFailure = { err ->
            lastFailureMs = System.currentTimeMillis()
            if (cachedRoads.isNotEmpty()) Result.success(cachedRoads)
            else Result.failure(err)
          },
        )
      } finally {
        isFetching.set(false)
      }
    }

  private suspend fun fetchWithHedgedMirrors(query: String): Result<Pair<Int, List<RoadPolyline>>> =
    coroutineScope {
      val startIdx = preferredEndpointIdx
      val winner = CompletableDeferred<Pair<Int, List<RoadPolyline>>>()
      val activeCalls = java.util.Collections.synchronizedList(mutableListOf<Call>())
      var lastError: Throwable? = null

      suspend fun tryEndpoint(idx: Int) {
        if (winner.isCompleted) return
        val endpoint = endpoints[idx]
        try {
          val body = "data=$query".toRequestBody("application/x-www-form-urlencoded".toMediaType())
          val request =
            Request.Builder()
              .url(endpoint)
              .post(body)
              .header("User-Agent", "FenixHudEbikeCompanion/1.2")
              .build()
          val call = client.newCall(request)
          activeCalls.add(call)
          call.execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Overpass HTTP ${resp.code}")
            val raw = resp.body?.string().orEmpty()
            val parsed = parseOverpassJson(raw)
            if (winner.complete(idx to parsed)) {
              activeCalls.forEach { c -> if (c !== call) runCatching { c.cancel() } }
            }
          }
        } catch (ce: CancellationException) {
          throw ce
        } catch (t: Throwable) {
          lastError = t
        }
      }

      val primaryJob = launch { tryEndpoint(startIdx) }
      val hedgeJob =
        launch {
          delay(HEDGED_BACKUP_DELAY_MS)
          if (!winner.isCompleted) {
            tryEndpoint((startIdx + 1) % endpoints.size)
          }
        }
      val thirdJob =
        launch {
          delay(HEDGED_BACKUP_DELAY_MS * 2)
          if (!winner.isCompleted) {
            tryEndpoint((startIdx + 2) % endpoints.size)
          }
        }

      primaryJob.join()
      if (!winner.isCompleted) hedgeJob.join()
      if (!winner.isCompleted) thirdJob.join()

      hedgeJob.cancel()
      thirdJob.cancel()

      if (winner.isCompleted) {
        Result.success(winner.await())
      } else {
        Result.failure(lastError ?: IllegalStateException("All Overpass mirrors failed"))
      }
    }

  private fun loadDiskTilesIfNeeded() {
    if (diskTilesLoaded) return
    val file = cacheFile ?: return
    synchronized(cacheLock) {
      if (diskTilesLoaded) return
      diskTilesLoaded = true
      if (!file.exists()) return
      try {
        val root = JSONObject(file.readText())
        val arr = root.optJSONArray("tiles") ?: return
        val now = System.currentTimeMillis()
        for (i in 0 until arr.length()) {
          val tObj = arr.optJSONObject(i) ?: continue
          val ts = tObj.optLong("ts", 0L)
          if (now - ts > TILE_TTL_MS) continue
          val lat = tObj.optDouble("lat")
          val lon = tObj.optDouble("lon")
          val rad = tObj.optInt("rad", 450)
          val roadsArr = tObj.optJSONArray("roads") ?: continue
          val roads = ArrayList<RoadPolyline>(roadsArr.length())
          for (r in 0 until roadsArr.length()) {
            val rObj = roadsArr.optJSONObject(r) ?: continue
            val hw = rObj.optString("h", "residential")
            val name = rObj.optString("n", "")
            val ptsArr = rObj.optJSONArray("p") ?: continue
            val pts = ArrayList<GeoPoint>(ptsArr.length() / 2)
            var p = 0
            while (p + 1 < ptsArr.length()) {
              pts.add(GeoPoint(ptsArr.optDouble(p), ptsArr.optDouble(p + 1)))
              p += 2
            }
            if (pts.size >= 2) roads.add(RoadPolyline(pts, hw, name))
          }
          if (roads.isNotEmpty()) {
            diskTiles.add(CachedTile(lat, lon, rad, ts, roads))
          }
        }
      } catch (_: Throwable) {
        diskTiles.clear()
      }
    }
  }

  private fun saveTileToDisk(tile: CachedTile) {
    val file = cacheFile ?: return
    if (tile.roads.isEmpty()) return
    synchronized(cacheLock) {
      // Replace any overlapping old tile within 120m to keep cache compact
      diskTiles.removeAll { VectorMapProjector.distanceMeters(it.lat, it.lon, tile.lat, tile.lon) < 120.0 }
      diskTiles.add(0, tile)
      while (diskTiles.size > MAX_DISK_TILES) {
        diskTiles.removeAt(diskTiles.lastIndex)
      }
      try {
        val root = JSONObject()
        val arr = JSONArray()
        for (t in diskTiles) {
          val tObj =
            JSONObject()
              .put("lat", t.lat)
              .put("lon", t.lon)
              .put("rad", t.radiusMeters)
              .put("ts", t.timestampMs)
          val roadsArr = JSONArray()
          for (road in t.roads) {
            val rObj =
              JSONObject()
                .put("h", road.highwayType)
                .put("n", road.name)
            val ptsArr = JSONArray()
            for (pt in road.points) {
              ptsArr.put(pt.lat)
              ptsArr.put(pt.lon)
            }
            rObj.put("p", ptsArr)
            roadsArr.put(rObj)
          }
          tObj.put("roads", roadsArr)
          arr.put(tObj)
        }
        root.put("tiles", arr)
        file.writeText(root.toString())
      } catch (_: Throwable) {
      }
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
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, 0.0, -90.0),
            offsetGeo(centerLat, centerLon, 0.0, d),
            offsetGeo(centerLat, centerLon, 180.0, d),
          ),
          "route",
        ),
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, 0.0, d),
            offsetGeo(centerLat, centerLon, 0.0, d + 160.0),
          ),
          "secondary",
        ),
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, -160.0, d),
            offsetGeo(centerLat, centerLon, 0.0, d),
          ),
          "residential",
        ),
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
        RoadPolyline(
          listOf(
            offsetGeo(centerLat, centerLon, 6.0, 80.0),
            offsetGeo(centerLat, centerLon, 65.0, 145.0),
            offsetGeo(centerLat, centerLon, 140.0, 175.0),
          ),
          "tertiary",
        ),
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
          RoadPolyline(
            listOf(
              offsetGeo(centerLat, centerLon, 0.0, -80.0),
              offsetGeo(centerLat, centerLon, 0.0, cy - r),
            ),
            "route",
          ),
          RoadPolyline(
            listOf(
              offsetGeo(centerLat, centerLon, r, cy),
              offsetGeo(centerLat, centerLon, 170.0, cy),
            ),
            "primary",
          ),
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
