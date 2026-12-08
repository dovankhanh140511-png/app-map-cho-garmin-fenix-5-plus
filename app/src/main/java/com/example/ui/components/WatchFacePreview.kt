package com.example.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import com.example.domain.model.WatchColorTheme
import com.example.domain.util.HudPacketCodec
import com.example.domain.util.VietnameseTextUtils
import kotlin.math.cos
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
  }

@Composable
fun FenixWatchPreview(
  telemetry: NavTelemetry,
  settings: HudSettings,
  modifier: Modifier = Modifier,
) {
  val palette = remember(settings.colorTheme) { paletteFor(settings.colorTheme) }

  Box(
    modifier = modifier.sizeIn(maxWidth = 310.dp, maxHeight = 310.dp).aspectRatio(1f).testTag("watch_preview_canvas"),
    contentAlignment = Alignment.Center,
  ) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      val outerRadius = size.minDimension * 0.46f
      val center = Offset(size.width / 2f, size.height / 2f)
      val screenRadius = outerRadius * 0.80f
      val scale = (screenRadius * 2f) / 240f

      // Draw 5 physical Garmin fēnix 5 Plus buttons on the bezel perimeter
      val buttonAnglesDeg = listOf(-150.0, -180.0, 150.0, -30.0, 30.0)
      for (deg in buttonAnglesDeg) {
        val rad = Math.toRadians(deg)
        val bx = center.x + (outerRadius + 4f * scale) * cos(rad).toFloat()
        val by = center.y + (outerRadius + 4f * scale) * sin(rad).toFloat()
        rotate(degrees = deg.toFloat(), pivot = Offset(bx, by)) {
          drawRoundRect(
            color = Color(0xFF334155),
            topLeft = Offset(bx - 5f * scale, by - 9f * scale),
            size = Size(10f * scale, 18f * scale),
            cornerRadius = CornerRadius(3f * scale, 3f * scale),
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
        style = Stroke(width = 1.5f * scale),
      )

      // 5 bezel Torx screws
      val screwAngles = listOf(-55.0, 55.0, 125.0, -125.0, 90.0)
      for (deg in screwAngles) {
        val rad = Math.toRadians(deg)
        val sx = center.x + (outerRadius * 0.92f) * cos(rad).toFloat()
        val sy = center.y + (outerRadius * 0.92f) * sin(rad).toFloat()
        drawCircle(color = Color(0xFF64748B), radius = 3.2f * scale, center = Offset(sx, sy))
        drawCircle(color = Color(0xFF0F172A), radius = 1.4f * scale, center = Offset(sx, sy))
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
        fun wx(x240: Float) = originX + x240 * scale
        fun wy(y240: Float) = originY + y240 * scale

        val rotationDeg = if (settings.hudStyle == HudStyle.HANDLEBAR_90) 90f else 0f

        rotate(degrees = rotationDeg, pivot = center) {
          // 1. Vector Road Map Layer (when enabled and not Minimal HUD)
          val drawMap =
            settings.showVectorMap && settings.hudStyle != HudStyle.MINIMAL_HUD
          if (drawMap) {
            // Subtle radar rings around vehicle (120, 165)
            drawCircle(
              color = palette.secondaryRoad.copy(alpha = 0.28f),
              radius = 52f * scale,
              center = Offset(wx(120f), wy(165f)),
              style = Stroke(width = 1f * scale),
            )
            drawCircle(
              color = palette.secondaryRoad.copy(alpha = 0.20f),
              radius = 104f * scale,
              center = Offset(wx(120f), wy(165f)),
              style = Stroke(width = 1f * scale),
            )

            // Secondary roads first, primary route on top
            for (seg in telemetry.vectorRoads.filter { !it.isPrimary }) {
              drawLine(
                color = palette.secondaryRoad,
                start = Offset(wx(seg.x1.toFloat()), wy(seg.y1.toFloat())),
                end = Offset(wx(seg.x2.toFloat()), wy(seg.y2.toFloat())),
                strokeWidth = 3.5f * scale,
                cap = StrokeCap.Round,
              )
            }
            for (seg in telemetry.vectorRoads.filter { it.isPrimary }) {
              drawLine(
                color = palette.primaryRoad,
                start = Offset(wx(seg.x1.toFloat()), wy(seg.y1.toFloat())),
                end = Offset(wx(seg.x2.toFloat()), wy(seg.y2.toFloat())),
                strokeWidth = 5.5f * scale,
                cap = StrokeCap.Round,
              )
            }

            // Vehicle chevron at (120, 165)
            val carPath =
              Path().apply {
                moveTo(wx(120f), wy(153f))
                lineTo(wx(129f), wy(173f))
                lineTo(wx(120f), wy(168f))
                lineTo(wx(111f), wy(173f))
                close()
              }
            drawPath(path = carPath, color = palette.arrowColor)
          }

          // 2. Top HUD header scrim for readability over vector roads
          if (drawMap) {
            val headerHeight =
              when (settings.hudStyle) {
                HudStyle.MAP_FOCUS -> 74f
                else -> 96f
              }
            drawRect(
              color = palette.bg.copy(alpha = 0.82f),
              topLeft = Offset(wx(0f), wy(0f)),
              size = Size(240f * scale, headerHeight * scale),
            )
          }

          // 3. Maneuver Arrow + Distance + Street Name + Speed according to HudStyle & TextPreset
          val distStr = HudPacketCodec.formatDistanceShort(telemetry.distanceToTurnMeters)
          val streetStr =
            VietnameseTextUtils.formatStreetForWatch(
              telemetry.streetName,
              settings.stripVietnameseAccents,
              maxChars = if (settings.textPreset == TextPreset.STREET_PRIORITY) 22 else 18,
            )
          val speedVal = HudPacketCodec.convertSpeed(telemetry.speedKmh, settings.speedUnit)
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
              drawManeuverArrow(
                maneuver = telemetry.maneuver,
                cx = wx(78f),
                cy = wy(42f),
                arrowSize = 20f * scale,
                color = palette.arrowColor,
              )
              drawWatchText(
                text = distStr,
                x = wx(144f),
                y = wy(48f),
                textSizePx = (distPx * 0.9f) * scale,
                color = palette.textPrimary,
                bold = true,
              )
              drawWatchText(
                text = streetStr,
                x = wx(120f),
                y = wy(68f),
                textSizePx = (streetPx * 0.9f) * scale,
                color = palette.textMuted,
                bold = false,
              )
            }

            HudStyle.MINIMAL_HUD -> {
              drawManeuverArrow(
                maneuver = telemetry.maneuver,
                cx = wx(120f),
                cy = wy(68f),
                arrowSize = 44f * scale,
                color = palette.arrowColor,
              )
              drawWatchText(
                text = distStr,
                x = wx(120f),
                y = wy(128f),
                textSizePx = (distPx * 1.28f) * scale,
                color = palette.textPrimary,
                bold = true,
              )
              drawWatchText(
                text = streetStr,
                x = wx(120f),
                y = wy(156f),
                textSizePx = (streetPx * 1.05f) * scale,
                color = palette.textMuted,
                bold = false,
              )
            }

            HudStyle.MAP_AND_HUD,
            HudStyle.HANDLEBAR_90 -> {
              drawManeuverArrow(
                maneuver = telemetry.maneuver,
                cx = wx(76f),
                cy = wy(48f),
                arrowSize = 25f * scale,
                color = palette.arrowColor,
              )
              drawWatchText(
                text = distStr,
                x = wx(146f),
                y = wy(55f),
                textSizePx = distPx * scale,
                color = palette.textPrimary,
                bold = true,
              )
              drawWatchText(
                text = streetStr,
                x = wx(120f),
                y = wy(86f),
                textSizePx = streetPx * scale,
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
              size = Size(pillW * scale, pillH * scale),
              cornerRadius = CornerRadius(14f * scale, 14f * scale),
            )
            drawRoundRect(
              color = palette.accent,
              topLeft = Offset(wx(120f - pillW / 2f), wy(pillTop)),
              size = Size(pillW * scale, pillH * scale),
              cornerRadius = CornerRadius(14f * scale, 14f * scale),
              style = Stroke(width = 1.4f * scale),
            )
            val speedFont = if (settings.hudStyle == HudStyle.MINIMAL_HUD) 21f else 16f
            drawWatchText(
              text = "$speedVal $unitStr",
              x = wx(120f),
              y = wy(pillTop + pillH * 0.72f),
              textSizePx = speedFont * scale,
              color = palette.textPrimary,
              bold = true,
            )
          }
        }

        // 5. Outer circular trip progress arc
        drawArc(
          color = palette.secondaryRoad.copy(alpha = 0.35f),
          startAngle = -90f,
          sweepAngle = 360f,
          useCenter = false,
          topLeft = Offset(center.x - screenRadius + 3f * scale, center.y - screenRadius + 3f * scale),
          size = Size((screenRadius - 3f * scale) * 2f, (screenRadius - 3f * scale) * 2f),
          style = Stroke(width = 4f * scale),
        )
        drawArc(
          color = palette.accent,
          startAngle = -90f,
          sweepAngle = (telemetry.progressFraction.coerceIn(0f, 1f) * 360f),
          useCenter = false,
          topLeft = Offset(center.x - screenRadius + 3f * scale, center.y - screenRadius + 3f * scale),
          size = Size((screenRadius - 3f * scale) * 2f, (screenRadius - 3f * scale) * 2f),
          style = Stroke(width = 4f * scale, cap = StrokeCap.Round),
        )

        // Subtle MIP glass diagonal sheen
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

private fun DrawScope.drawWatchText(
  text: String,
  x: Float,
  y: Float,
  textSizePx: Float,
  color: Color,
  bold: Boolean,
) {
  drawContext.canvas.nativeCanvas.apply {
    val paint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toArgb()
        this.textSize = textSizePx
        this.textAlign = Paint.Align.CENTER
        this.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
      }
    drawText(text, x, y, paint)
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
