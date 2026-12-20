package com.example.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.HudSettings
import com.example.domain.model.HudStyle
import com.example.domain.model.ManeuverType
import com.example.domain.model.NavTelemetry
import com.example.domain.model.SpeedUnit
import com.example.domain.model.TextPreset
import com.example.domain.model.VectorSegment
import com.example.domain.model.WatchColorTheme
import com.example.domain.util.HudPacketCodec
import com.example.domain.util.VietnameseTextUtils
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private data class WatchPalette(
  val bg: Color,
  val secondaryRoad: Color,
  val primaryRoad: Color,
  val arrowColor: Color,
  val textPrimary: Color,
  val textMuted: Color,
  val speedBg: Color,
  val accent: Color,
)

private data class SegmentPair(
  val from: VectorSegment?,
  val to: VectorSegment,
)

private fun paletteFor(theme: WatchColorTheme): WatchPalette =
  when (theme) {
    WatchColorTheme.HIGH_CONTRAST_DARK ->
      WatchPalette(
        bg = Color(0xFF000000),
        secondaryRoad = Color(0xFF5A6577),
        primaryRoad = Color(0xFF00E5FF),
        arrowColor = Color(0xFFFFD600),
        textPrimary = Color(0xFFFFFFFF),
        textMuted = Color(0xFFB0BEC5),
        speedBg = Color(0xFF101C2B),
        accent = Color(0xFF00E5FF),
      )
    WatchColorTheme.DAYLIGHT_WHITE ->
      WatchPalette(
        bg = Color(0xFFF8FAFC),
        secondaryRoad = Color(0xFF94A3B8),
        primaryRoad = Color(0xFF0057B8),
        arrowColor = Color(0xFF0F172A),
        textPrimary = Color(0xFF0F172A),
        textMuted = Color(0xFF334155),
        speedBg = Color(0xFFE2E8F0),
        accent = Color(0xFF0284C7),
      )
    WatchColorTheme.TACTICAL_GREEN ->
      WatchPalette(
        bg = Color(0xFF050F07),
        secondaryRoad = Color(0xFF1E4D2B),
        primaryRoad = Color(0xFF4ADE80),
        arrowColor = Color(0xFFBEF264),
        textPrimary = Color(0xFFECFCCB),
        textMuted = Color(0xFF86EFAC),
        speedBg = Color(0xFF0D2614),
        accent = Color(0xFF4ADE80),
      )
    WatchColorTheme.NIGHT_ULTRA_MIP ->
      WatchPalette(
        bg = Color(0xFF000000),
        secondaryRoad = Color(0xFF334155),
        primaryRoad = Color(0xFF00E5FF),
        arrowColor = Color(0xFFFFD600),
        textPrimary = Color(0xFFFFFFFF),
        textMuted = Color(0xFF94A3B8),
        speedBg = Color(0xFF000000),
        accent = Color(0xFF00E5FF),
      )
  }

private fun pairRoadSegments(
  previous: List<VectorSegment>,
  current: List<VectorSegment>,
): List<SegmentPair> {
  if (previous.isEmpty()) return current.map { SegmentPair(null, it) }
  val usedPrev = BooleanArray(previous.size)
  return current.map { target ->
    val tMidX = (target.x1 + target.x2) * 0.5f
    val tMidY = (target.y1 + target.y2) * 0.5f
    var bestIdx = -1
    var bestDist = 58f
    for (i in previous.indices) {
      if (usedPrev[i]) continue
      val cand = previous[i]
      if (cand.isPrimary != target.isPrimary) continue
      val cMidX = (cand.x1 + cand.x2) * 0.5f
      val cMidY = (cand.y1 + cand.y2) * 0.5f
      val d = hypot(tMidX - cMidX, tMidY - cMidY)
      if (d < bestDist) {
        bestDist = d
        bestIdx = i
      }
    }
    if (bestIdx >= 0) {
      usedPrev[bestIdx] = true
      SegmentPair(previous[bestIdx], target)
    } else {
      SegmentPair(null, target)
    }
  }
}

@Composable
fun FenixWatchPreview(
  telemetry: NavTelemetry,
  settings: HudSettings,
  modifier: Modifier = Modifier,
) {
  val palette = remember(settings.colorTheme) { paletteFor(settings.colorTheme) }

  // Google-Maps-like 60fps road interpolation between 1Hz GPS/sim packets
  var previousRoads by remember { mutableStateOf<List<VectorSegment>>(emptyList()) }
  var renderedTargetRoads by remember { mutableStateOf(telemetry.vectorRoads) }
  var lastScenario by remember { mutableStateOf(telemetry.activeScenario) }
  val roadTransition = remember { Animatable(1f) }

  LaunchedEffect(telemetry.vectorRoads, telemetry.timestampMs) {
    val scenarioChanged = telemetry.activeScenario != lastScenario
    previousRoads = renderedTargetRoads
    renderedTargetRoads = telemetry.vectorRoads
    lastScenario = telemetry.activeScenario
    roadTransition.snapTo(0f)
    roadTransition.animateTo(
      targetValue = 1f,
      animationSpec =
        if (scenarioChanged) tween(durationMillis = 420, easing = FastOutSlowInEasing)
        else tween(durationMillis = 920, easing = LinearEasing),
    )
  }

  val pairedSegments =
    remember(previousRoads, renderedTargetRoads) {
      pairRoadSegments(previousRoads, renderedTargetRoads)
    }

  // Smoothly animated HUD rotation (Handlebar 90 deg), trip progress, distance & speed
  val animatedHudRotation by
    animateFloatAsState(
      targetValue = if (settings.hudStyle == HudStyle.HANDLEBAR_90) 90f else 0f,
      animationSpec = spring(dampingRatio = 0.78f, stiffness = 320f),
      label = "hud_rotation",
    )

  val animatedProgress by
    animateFloatAsState(
      targetValue = telemetry.progressFraction.coerceIn(0f, 1f),
      animationSpec = tween(durationMillis = 800, easing = FastOutSlowInEasing),
      label = "trip_progress",
    )

  val animatedDistanceMeters by
    animateIntAsState(
      targetValue = telemetry.distanceToTurnMeters,
      animationSpec = tween(durationMillis = 880, easing = LinearEasing),
      label = "distance_meters",
    )

  val targetDisplaySpeed = HudPacketCodec.convertSpeed(telemetry.speedKmh, settings.speedUnit)
  val animatedSpeed by
    animateIntAsState(
      targetValue = targetDisplaySpeed,
      animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing),
      label = "speed_readout",
    )

  // Maneuver arrow smooth pop-in & subtle turn lean
  val arrowPop = remember { Animatable(1f) }
  LaunchedEffect(telemetry.maneuver) {
    arrowPop.snapTo(0.76f)
    arrowPop.animateTo(1f, animationSpec = spring(dampingRatio = 0.62f, stiffness = 380f))
  }

  val infiniteTransition = rememberInfiniteTransition(label = "nav_pulse")
  val navBeamPulse by
    infiniteTransition.animateFloat(
      initialValue = 0.88f,
      targetValue = 1.14f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
          repeatMode = RepeatMode.Reverse,
        ),
      label = "nav_beam_pulse",
    )

  // Smoothly animated circular heading & yaw lean reflecting real movement direction
  var continuousBearing by remember { mutableStateOf(telemetry.bearingDeg) }
  LaunchedEffect(telemetry.bearingDeg) {
    var diff = (telemetry.bearingDeg - continuousBearing) % 360f
    if (diff > 180f) diff -= 360f
    if (diff < -180f) diff += 360f
    continuousBearing += diff
  }

  val animatedBearing by
    animateFloatAsState(
      targetValue = continuousBearing,
      animationSpec = tween(durationMillis = 700, easing = FastOutSlowInEasing),
      label = "heading_bearing",
    )

  Box(
    modifier =
      modifier
        .sizeIn(maxWidth = 310.dp, maxHeight = 310.dp)
        .aspectRatio(1f)
        .testTag("watch_preview_canvas"),
    contentAlignment = Alignment.Center,
  ) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      val outerRadius = size.minDimension * 0.46f
      val center = Offset(size.width / 2f, size.height / 2f)
      val screenRadius = outerRadius * 0.80f
      val scaleFactor = (screenRadius * 2f) / 240f

      // Draw 5 physical Garmin fēnix 5 Plus buttons on the bezel perimeter
      val buttonAnglesDeg = listOf(-150.0, -180.0, 150.0, -30.0, 30.0)
      for (deg in buttonAnglesDeg) {
        val rad = Math.toRadians(deg)
        val bx = center.x + (outerRadius + 4f * scaleFactor) * cos(rad).toFloat()
        val by = center.y + (outerRadius + 4f * scaleFactor) * sin(rad).toFloat()
        rotate(degrees = deg.toFloat(), pivot = Offset(bx, by)) {
          drawRoundRect(
            color = Color(0xFF334155),
            topLeft = Offset(bx - 5f * scaleFactor, by - 9f * scaleFactor),
            size = Size(10f * scaleFactor, 18f * scaleFactor),
            cornerRadius = CornerRadius(3f * scaleFactor, 3f * scaleFactor),
          )
        }
      }

      // Outer DLC Titanium Bezel
      drawCircle(
        brush =
          Brush.linearGradient(
            colors = listOf(Color(0xFF3B4554), Color(0xFF14181F), Color(0xFF2D3644)),
            start = Offset(0f, 0f),
            end = Offset(size.width, size.height),
          ),
        radius = outerRadius,
        center = center,
      )

      // Inner metallic chapter ring
      drawCircle(
        color = Color(0xFF0A0D12),
        radius = outerRadius * 0.86f,
        center = center,
      )
      drawCircle(
        color = Color(0xFF475569),
        radius = outerRadius * 0.86f,
        center = center,
        style = Stroke(width = 1.5f * scaleFactor),
      )

      // 5 bezel Torx screws
      val screwAngles = listOf(-55.0, 55.0, 125.0, -125.0, 90.0)
      for (deg in screwAngles) {
        val rad = Math.toRadians(deg)
        val sx = center.x + (outerRadius * 0.92f) * cos(rad).toFloat()
        val sy = center.y + (outerRadius * 0.92f) * sin(rad).toFloat()
        drawCircle(color = Color(0xFF64748B), radius = 3.2f * scaleFactor, center = Offset(sx, sy))
        drawCircle(color = Color(0xFF0F172A), radius = 1.4f * scaleFactor, center = Offset(sx, sy))
      }

      // Clipped 240x240 logical watch screen
      val screenClip =
        Path().apply {
          addOval(
            androidx.compose.ui.geometry.Rect(
              left = center.x - screenRadius,
              top = center.y - screenRadius,
              right = center.x + screenRadius,
              bottom = center.y + screenRadius,
            )
          )
        }

      clipPath(screenClip) {
        drawCircle(color = palette.bg, radius = screenRadius, center = center)

        val originX = center.x - screenRadius
        val originY = center.y - screenRadius
        fun wx(x240: Float) = originX + x240 * scaleFactor
        fun wy(y240: Float) = originY + y240 * scaleFactor

        val t = roadTransition.value

        rotate(degrees = animatedHudRotation, pivot = center) {
          // 1. Vector Road Map Layer (smooth 60fps interpolated segments + compass ring)
          val drawMap = settings.showVectorMap && settings.hudStyle != HudStyle.MINIMAL_HUD
          if (drawMap) {
            drawCircle(
              color = palette.secondaryRoad.copy(alpha = 0.28f),
              radius = 52f * scaleFactor,
              center = Offset(wx(120f), wy(165f)),
              style = Stroke(width = 1f * scaleFactor),
            )
            drawCircle(
              color = palette.secondaryRoad.copy(alpha = 0.20f),
              radius = 104f * scaleFactor,
              center = Offset(wx(120f), wy(165f)),
              style = Stroke(width = 1f * scaleFactor),
            )

            // Draw secondary roads first (thin 2.2px in Night MIP mode), primary route on top
            val isNightUltra = settings.colorTheme == WatchColorTheme.NIGHT_ULTRA_MIP
            val secondaryStroke = if (isNightUltra) 2.2f else 3.5f
            for (pair in pairedSegments) {
              if (pair.to.isPrimary) continue
              val prev = pair.from
              val x1 = if (prev != null) prev.x1 + (pair.to.x1 - prev.x1) * t else pair.to.x1.toFloat()
              val y1 = if (prev != null) prev.y1 + (pair.to.y1 - prev.y1) * t else pair.to.y1.toFloat()
              val x2 = if (prev != null) prev.x2 + (pair.to.x2 - prev.x2) * t else pair.to.x2.toFloat()
              val y2 = if (prev != null) prev.y2 + (pair.to.y2 - prev.y2) * t else pair.to.y2.toFloat()
              drawLine(
                color = palette.secondaryRoad.copy(alpha = if (prev == null) t else 1f),
                start = Offset(wx(x1), wy(y1)),
                end = Offset(wx(x2), wy(y2)),
                strokeWidth = secondaryStroke * scaleFactor,
                cap = StrokeCap.Round,
              )
            }
            for (pair in pairedSegments) {
              if (!pair.to.isPrimary) continue
              val prev = pair.from
              val x1 = if (prev != null) prev.x1 + (pair.to.x1 - prev.x1) * t else pair.to.x1.toFloat()
              val y1 = if (prev != null) prev.y1 + (pair.to.y1 - prev.y1) * t else pair.to.y1.toFloat()
              val x2 = if (prev != null) prev.x2 + (pair.to.x2 - prev.x2) * t else pair.to.x2.toFloat()
              val y2 = if (prev != null) prev.y2 + (pair.to.y2 - prev.y2) * t else pair.to.y2.toFloat()
              val alpha = if (prev == null) t else 1f
              drawLine(
                color = palette.bg.copy(alpha = 0.78f * alpha),
                start = Offset(wx(x1), wy(y1)),
                end = Offset(wx(x2), wy(y2)),
                strokeWidth = 8.2f * scaleFactor,
                cap = StrokeCap.Round,
              )
              drawLine(
                color = palette.primaryRoad.copy(alpha = alpha),
                start = Offset(wx(x1), wy(y1)),
                end = Offset(wx(x2), wy(y2)),
                strokeWidth = 5.5f * scaleFactor,
                cap = StrokeCap.Round,
              )
            }

            // Straight-ahead watch direction beam + position ring + chevron at (120, 165)
            val carPivot = Offset(wx(120f), wy(165f))
            if (settings.colorTheme != WatchColorTheme.NIGHT_ULTRA_MIP) {
              val beamPath =
                Path().apply {
                  moveTo(wx(120f), wy(162f))
                  lineTo(wx(120f - 22f * navBeamPulse), wy(162f - 40f * navBeamPulse))
                  lineTo(wx(120f + 22f * navBeamPulse), wy(162f - 40f * navBeamPulse))
                  close()
                }
              drawPath(
                path = beamPath,
                brush =
                  Brush.verticalGradient(
                    colors = listOf(Color.Transparent, palette.primaryRoad.copy(alpha = 0.28f)),
                    startY = wy(120f),
                    endY = wy(166f),
                  ),
              )
              drawCircle(
                color = palette.arrowColor.copy(alpha = 0.24f),
                radius = 15f * scaleFactor * navBeamPulse,
                center = carPivot,
              )
            }
            val carPath =
              Path().apply {
                moveTo(wx(120f), wy(152f))
                lineTo(wx(130f), wy(174f))
                lineTo(wx(120f), wy(168.5f))
                lineTo(wx(110f), wy(174f))
                close()
              }
            drawPath(path = carPath, color = palette.arrowColor)
          }

          // Orbiting North ("N") indicator reflecting live heading
          val northAngleRad = Math.toRadians(-animatedBearing.toDouble())
          val nx240 = 120f + 106f * sin(northAngleRad).toFloat()
          val ny240 = 120f - 106f * cos(northAngleRad).toFloat()
          drawCircle(
            color = Color(0xFFEF4444),
            radius = 8.5f * scaleFactor,
            center = Offset(wx(nx240), wy(ny240)),
          )
          drawWatchText(
            text = "N",
            x = wx(nx240),
            y = wy(ny240 + 3.2f),
            textSizePx = 9.5f * scaleFactor,
            color = Color.White,
            bold = true,
          )

          // 2. Top HUD header scrim for readability over vector roads (leaves turn zone y=76..165 unobstructed)
          if (drawMap) {
            val headerHeight =
              when (settings.hudStyle) {
                HudStyle.MAP_FOCUS -> 68f
                else -> 76f
              }
            drawRect(
              brush =
                Brush.verticalGradient(
                  colors = listOf(palette.bg.copy(alpha = 0.90f), palette.bg.copy(alpha = 0.72f), Color.Transparent),
                  startY = wy(0f),
                  endY = wy(headerHeight + 6f),
                ),
              topLeft = Offset(wx(0f), wy(0f)),
              size = Size(240f * scaleFactor, (headerHeight + 6f) * scaleFactor),
            )
          }

          // 3. Maneuver Arrow + Distance + Street Name + Speed according to HudStyle & TextPreset
          val distStr = HudPacketCodec.formatDistanceShort(animatedDistanceMeters)
          val streetStr =
            VietnameseTextUtils.formatStreetForWatch(
              telemetry.streetName,
              settings.stripVietnameseAccents,
              maxChars = if (settings.textPreset == TextPreset.STREET_PRIORITY) 22 else 18,
            )
          val unitStr = if (settings.speedUnit == SpeedUnit.MPH) "mph" else "km/h"

          val (distPx, streetPx) =
            when (settings.textPreset) {
              TextPreset.BALANCED -> 24f to 13.5f
              TextPreset.STREET_PRIORITY -> 20f to 16.5f
              TextPreset.DISTANCE_PRIORITY -> 30f to 12.5f
              TextPreset.EXTRA_LARGE -> 28f to 16f
            }

          when (settings.hudStyle) {
            HudStyle.MAP_FOCUS -> {
              scale(arrowPop.value, pivot = Offset(wx(78f), wy(36f))) {
                drawManeuverArrow(
                  maneuver = telemetry.maneuver,
                  cx = wx(78f),
                  cy = wy(36f),
                  arrowSize = 18f * scaleFactor,
                  color = palette.arrowColor,
                )
              }
              drawWatchText(
                text = distStr,
                x = wx(144f),
                y = wy(43f),
                textSizePx = (distPx * 0.88f) * scaleFactor,
                color = palette.textPrimary,
                bold = true,
              )
              drawWatchText(
                text = streetStr,
                x = wx(120f),
                y = wy(63f),
                textSizePx = (streetPx * 0.88f) * scaleFactor,
                color = palette.textMuted,
                bold = false,
              )
            }

            HudStyle.MINIMAL_HUD -> {
              scale(arrowPop.value, pivot = Offset(wx(120f), wy(68f))) {
                drawManeuverArrow(
                  maneuver = telemetry.maneuver,
                  cx = wx(120f),
                  cy = wy(68f),
                  arrowSize = 44f * scaleFactor,
                  color = palette.arrowColor,
                )
              }
              drawWatchText(
                text = distStr,
                x = wx(120f),
                y = wy(128f),
                textSizePx = (distPx * 1.28f) * scaleFactor,
                color = palette.textPrimary,
                bold = true,
              )
              drawWatchText(
                text = streetStr,
                x = wx(120f),
                y = wy(156f),
                textSizePx = (streetPx * 1.05f) * scaleFactor,
                color = palette.textMuted,
                bold = false,
              )
            }

            HudStyle.MAP_AND_HUD,
            HudStyle.HANDLEBAR_90 -> {
              scale(arrowPop.value, pivot = Offset(wx(78f), wy(38f))) {
                drawManeuverArrow(
                  maneuver = telemetry.maneuver,
                  cx = wx(78f),
                  cy = wy(38f),
                  arrowSize = 20f * scaleFactor,
                  color = palette.arrowColor,
                )
              }
              drawWatchText(
                text = distStr,
                x = wx(146f),
                y = wy(45f),
                textSizePx = (distPx * 0.94f) * scaleFactor,
                color = palette.textPrimary,
                bold = true,
              )
              drawWatchText(
                text = streetStr,
                x = wx(120f),
                y = wy(68f),
                textSizePx = (streetPx * 0.94f) * scaleFactor,
                color = palette.textMuted,
                bold = false,
              )
            }
          }

          // 4. Bottom Speed Pill (when enabled)
          if (settings.showSpeed) {
            val pillW = if (settings.hudStyle == HudStyle.MINIMAL_HUD) 108f else 90f
            val pillH = if (settings.hudStyle == HudStyle.MINIMAL_HUD) 36f else 28f
            val pillTop = if (settings.hudStyle == HudStyle.MINIMAL_HUD) 178f else 196f
            drawRoundRect(
              color = palette.speedBg,
              topLeft = Offset(wx(120f - pillW / 2f), wy(pillTop)),
              size = Size(pillW * scaleFactor, pillH * scaleFactor),
              cornerRadius = CornerRadius(14f * scaleFactor, 14f * scaleFactor),
            )
            drawRoundRect(
              color = palette.accent,
              topLeft = Offset(wx(120f - pillW / 2f), wy(pillTop)),
              size = Size(pillW * scaleFactor, pillH * scaleFactor),
              cornerRadius = CornerRadius(14f * scaleFactor, 14f * scaleFactor),
              style = Stroke(width = 1.4f * scaleFactor),
            )
            val speedFont = if (settings.hudStyle == HudStyle.MINIMAL_HUD) 21f else 16f
            drawWatchText(
              text = "$animatedSpeed $unitStr",
              x = wx(120f),
              y = wy(pillTop + pillH * 0.72f),
              textSizePx = speedFont * scaleFactor,
              color = palette.textPrimary,
              bold = true,
            )
          }
        }

        // 5. Outer circular trip progress arc (smoothly animated)
        drawArc(
          color = palette.secondaryRoad.copy(alpha = 0.35f),
          startAngle = -90f,
          sweepAngle = 360f,
          useCenter = false,
          topLeft =
            Offset(
              center.x - screenRadius + 3f * scaleFactor,
              center.y - screenRadius + 3f * scaleFactor,
            ),
          size =
            Size(
              (screenRadius - 3f * scaleFactor) * 2f,
              (screenRadius - 3f * scaleFactor) * 2f,
            ),
          style = Stroke(width = 4f * scaleFactor),
        )
        drawArc(
          color = palette.accent,
          startAngle = -90f,
          sweepAngle = (animatedProgress * 360f),
          useCenter = false,
          topLeft =
            Offset(
              center.x - screenRadius + 3f * scaleFactor,
              center.y - screenRadius + 3f * scaleFactor,
            ),
          size =
            Size(
              (screenRadius - 3f * scaleFactor) * 2f,
              (screenRadius - 3f * scaleFactor) * 2f,
            ),
          style = Stroke(width = 4f * scaleFactor, cap = StrokeCap.Round),
        )

        // Subtle MIP glass diagonal sheen (omitted in Night Ultra MIP for deep pure black)
        if (settings.colorTheme != WatchColorTheme.NIGHT_ULTRA_MIP) {
          drawCircle(
            brush =
              Brush.linearGradient(
                colors = listOf(Color.White.copy(alpha = 0.09f), Color.Transparent),
                start = Offset(center.x - screenRadius, center.y - screenRadius),
                end = Offset(center.x + screenRadius * 0.2f, center.y + screenRadius * 0.2f),
              ),
            radius = screenRadius,
            center = center,
          )
        }
      }
    }
  }
}

private val sharedWatchTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)

private fun DrawScope.drawWatchText(
  text: String,
  x: Float,
  y: Float,
  textSizePx: Float,
  color: Color,
  bold: Boolean,
) {
  drawContext.canvas.nativeCanvas.apply {
    sharedWatchTextPaint.color = color.toArgb()
    sharedWatchTextPaint.textSize = textSizePx
    sharedWatchTextPaint.textAlign = Paint.Align.CENTER
    sharedWatchTextPaint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    drawText(text, x, y, sharedWatchTextPaint)
  }
}

private fun DrawScope.drawManeuverArrow(
  maneuver: ManeuverType,
  cx: Float,
  cy: Float,
  arrowSize: Float,
  color: Color,
) {
  val s = arrowSize
  when (maneuver) {
    ManeuverType.STRAIGHT -> {
      val path =
        Path().apply {
          moveTo(cx, cy - s)
          lineTo(cx + s * 0.6f, cy - s * 0.2f)
          lineTo(cx + s * 0.22f, cy - s * 0.2f)
          lineTo(cx + s * 0.22f, cy + s)
          lineTo(cx - s * 0.22f, cy + s)
          lineTo(cx - s * 0.22f, cy - s * 0.2f)
          lineTo(cx - s * 0.6f, cy - s * 0.2f)
          close()
        }
      drawPath(path, color)
    }

    ManeuverType.RIGHT -> {
      val path =
        Path().apply {
          moveTo(cx - s * 0.45f, cy + s)
          lineTo(cx - s * 0.45f, cy - s * 0.3f)
          lineTo(cx + s * 0.25f, cy - s * 0.3f)
          lineTo(cx + s * 0.25f, cy - s * 0.72f)
          lineTo(cx + s * 0.9f, cy - s * 0.08f)
          lineTo(cx + s * 0.25f, cy + s * 0.56f)
          lineTo(cx + s * 0.25f, cy + s * 0.14f)
          lineTo(cx - s * 0.08f, cy + s * 0.14f)
          lineTo(cx - s * 0.08f, cy + s)
          close()
        }
      drawPath(path, color)
    }

    ManeuverType.LEFT -> {
      val path =
        Path().apply {
          moveTo(cx + s * 0.45f, cy + s)
          lineTo(cx + s * 0.45f, cy - s * 0.3f)
          lineTo(cx - s * 0.25f, cy - s * 0.3f)
          lineTo(cx - s * 0.25f, cy - s * 0.72f)
          lineTo(cx - s * 0.9f, cy - s * 0.08f)
          lineTo(cx - s * 0.25f, cy + s * 0.56f)
          lineTo(cx - s * 0.25f, cy + s * 0.14f)
          lineTo(cx + s * 0.08f, cy + s * 0.14f)
          lineTo(cx + s * 0.08f, cy + s)
          close()
        }
      drawPath(path, color)
    }

    ManeuverType.SLIGHT_RIGHT -> {
      rotate(degrees = 35f, pivot = Offset(cx, cy)) {
        drawManeuverArrow(ManeuverType.STRAIGHT, cx, cy, s, color)
      }
    }

    ManeuverType.SLIGHT_LEFT -> {
      rotate(degrees = -35f, pivot = Offset(cx, cy)) {
        drawManeuverArrow(ManeuverType.STRAIGHT, cx, cy, s, color)
      }
    }

    ManeuverType.U_TURN -> {
      drawArc(
        color = color,
        startAngle = 180f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(cx - s * 0.55f, cy - s * 0.75f),
        size = Size(s * 1.1f, s * 1.0f),
        style = Stroke(width = s * 0.32f, cap = StrokeCap.Round),
      )
      drawLine(
        color = color,
        start = Offset(cx - s * 0.55f, cy - s * 0.25f),
        end = Offset(cx - s * 0.55f, cy + s * 0.85f),
        strokeWidth = s * 0.32f,
        cap = StrokeCap.Round,
      )
      val head =
        Path().apply {
          moveTo(cx + s * 0.55f, cy + s * 0.55f)
          lineTo(cx + s * 0.15f, cy - s * 0.05f)
          lineTo(cx + s * 0.95f, cy - s * 0.05f)
          close()
        }
      drawPath(head, color)
    }

    ManeuverType.ROUNDABOUT -> {
      drawCircle(
        color = color,
        radius = s * 0.52f,
        center = Offset(cx, cy + s * 0.05f),
        style = Stroke(width = s * 0.26f),
      )
      drawLine(
        color = color,
        start = Offset(cx, cy + s * 0.58f),
        end = Offset(cx, cy + s),
        strokeWidth = s * 0.28f,
        cap = StrokeCap.Round,
      )
      val exitArrow =
        Path().apply {
          moveTo(cx + s * 0.48f, cy + s * 0.05f)
          lineTo(cx + s * 0.96f, cy + s * 0.05f)
          lineTo(cx + s * 0.72f, cy - s * 0.25f)
          close()
        }
      drawPath(exitArrow, color)
    }

    ManeuverType.DESTINATION -> {
      drawCircle(
        color = color,
        radius = s * 0.62f,
        center = Offset(cx, cy - s * 0.1f),
        style = Stroke(width = s * 0.26f),
      )
      drawCircle(color = color, radius = s * 0.28f, center = Offset(cx, cy - s * 0.1f))
      drawLine(
        color = color,
        start = Offset(cx, cy + s * 0.5f),
        end = Offset(cx, cy + s),
        strokeWidth = s * 0.28f,
        cap = StrokeCap.Round,
      )
    }
  }
}
