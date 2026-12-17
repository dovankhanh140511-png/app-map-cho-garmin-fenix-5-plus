package com.example.service

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import com.example.domain.model.ManeuverType
import java.util.Locale
import java.util.regex.Pattern
import kotlin.math.abs

class MapsNotificationListenerService : NotificationListenerService() {
  companion object {
    private const val MAPS_PACKAGE = "com.google.android.apps.maps"
    private val DIST_PATTERN =
      Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(m|km|mi|ft)\\b", Pattern.CASE_INSENSITIVE)
    private val ETA_PATTERN = Pattern.compile("(\\d{1,2}:\\d{2})")

    fun tryRequestRebind(context: Context) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        try {
          requestRebind(ComponentName(context, MapsNotificationListenerService::class.java))
        } catch (_: Throwable) {
        }
      }
    }
  }

  private var lastMapsLogMs = 0L
  private var lastAutoStartAttemptMs = 0L
  private var lastNotifSig: String = ""
  private var lastNotifSentMs = 0L

  override fun onCreate() {
    super.onCreate()
    NavStateBus.ensureInitialized(applicationContext)
  }

  override fun onListenerConnected() {
    super.onListenerConnected()
    NavStateBus.ensureInitialized(applicationContext)
    NavStateBus.connectIqBridge.logDiagnostic(
      "MAPS",
      "Notification listener bound cleanly on OS",
      true,
    )
  }

  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    if (sbn == null || sbn.packageName != MAPS_PACKAGE) return
    val notification = sbn.notification ?: return
    val extras = notification.extras ?: return

    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
    val titleBig = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim().orEmpty()
    val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
    val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
    val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
    val infoText = extras.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString()?.trim().orEmpty()

    if (title.isBlank() && text.isBlank() && bigText.isBlank() && subText.isBlank()) return

    ensureLiveTrackingStarted()

    val combined = "$title $titleBig $text $bigText $subText".lowercase(Locale.getDefault())
    var maneuver = detectManeuver(combined)
    if (maneuver == ManeuverType.STRAIGHT) {
      classifyNotificationArrowIcon(notification)?.let { iconManeuver ->
        maneuver = iconManeuver
      }
    }

    val (distMeters, distLabel) =
      parseDistanceOrNull(title)
        ?: parseDistanceOrNull(text)
        ?: parseDistanceOrNull(bigText)
        ?: parseDistanceOrNull(subText)
        ?: parseDistanceOrNull(infoText)
        ?: (100 to "100 m")

    val streetName = extractStreetName(title, text, bigText)
    val eta = extractEta("$subText $infoText $text")
    val remaining = extractRemainingDistance("$subText $infoText $text", distLabel)
    val continueAction = findContinueAction(notification)

    val now = System.currentTimeMillis()
    val sig = "${maneuver.code}|$distMeters|$streetName"
    if (sig == lastNotifSig && (now - lastNotifSentMs) < 1200L) {
      return
    }
    lastNotifSig = sig
    lastNotifSentMs = now

    if (now - lastMapsLogMs > 4000L) {
      lastMapsLogMs = now
      NavStateBus.connectIqBridge.logDiagnostic(
        "MAPS",
        "Maps RX: ${maneuver.name} $distLabel | $streetName",
        true,
      )
    }

    NavStateBus.updateMapsNotificationData(
      maneuver = maneuver,
      distanceMeters = distMeters,
      distanceText = distLabel,
      streetName = streetName,
      remainingDistanceText = remaining,
      etaText = eta,
      continueIntent = continueAction,
    )
  }

  private fun ensureLiveTrackingStarted() {
    if (NavStateBus.isLiveTrackingActive.value) return
    val now = System.currentTimeMillis()
    if (now - lastAutoStartAttemptMs < 15_000L) return
    lastAutoStartAttemptMs = now

    val hasFine =
      ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    val hasCoarse =
      ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    if (!hasFine && !hasCoarse) return

    try {
      HudNavigationService.start(applicationContext)
    } catch (_: Throwable) {
    }
  }

  private fun detectManeuver(lowerText: String): ManeuverType {
    return when {
      lowerText.contains("vòng xuyến") ||
        lowerText.contains("vòng xoay") ||
        lowerText.contains("lối ra thứ") ||
        lowerText.contains("roundabout") ||
        lowerText.contains("rotary") -> ManeuverType.ROUNDABOUT

      lowerText.contains("quay đầu") ||
        lowerText.contains("u-turn") ||
        lowerText.contains("make a u") -> ManeuverType.U_TURN

      lowerText.contains("chếch sang phải") ||
        lowerText.contains("rẽ nhẹ phải") ||
        lowerText.contains("giữ bên phải") ||
        lowerText.contains("slight right") ||
        lowerText.contains("keep right") -> ManeuverType.SLIGHT_RIGHT

      lowerText.contains("chếch sang trái") ||
        lowerText.contains("rẽ nhẹ trái") ||
        lowerText.contains("giữ bên trái") ||
        lowerText.contains("slight left") ||
        lowerText.contains("keep left") -> ManeuverType.SLIGHT_LEFT

      lowerText.contains("rẽ phải") ||
        lowerText.contains("quẹo phải") ||
        lowerText.contains("sang phải") ||
        lowerText.contains("bên phải") ||
        lowerText.contains("turn right") -> ManeuverType.RIGHT

      lowerText.contains("rẽ trái") ||
        lowerText.contains("quẹo trái") ||
        lowerText.contains("sang trái") ||
        lowerText.contains("bên trái") ||
        lowerText.contains("turn left") -> ManeuverType.LEFT

      lowerText.contains("đã đến") ||
        lowerText.contains("điểm đến") ||
        lowerText.contains("arrived") ||
        lowerText.contains("destination") -> ManeuverType.DESTINATION

      else -> ManeuverType.STRAIGHT
    }
  }

  private fun classifyNotificationArrowIcon(notification: Notification): ManeuverType? {
    var bmp: Bitmap? = null
    return try {
      val icon = notification.getLargeIcon() ?: return null
      val drawable = icon.loadDrawable(this) ?: return null
      val size = 32
      val created = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
      bmp = created
      val canvas = Canvas(created)
      drawable.setBounds(0, 0, size, size)
      drawable.draw(canvas)

      val cornerAlpha = Color.alpha(created.getPixel(1, 1))
      val useAlphaMask = cornerAlpha < 64

      var topSumX = 0f
      var topCount = 0
      var botSumX = 0f
      var botCount = 0
      var upperLeft = 0
      var upperRight = 0

      for (y in 2 until size - 2) {
        for (x in 2 until size - 2) {
          val px = created.getPixel(x, y)
          val alpha = Color.alpha(px)
          val isFg =
            if (useAlphaMask) {
              alpha > 96
            } else {
              val lum =
                (Color.red(px) * 299 + Color.green(px) * 587 + Color.blue(px) * 114) / 1000
              alpha > 128 && lum > 195
            }
          if (!isFg) continue

          if (y < size / 2) {
            topSumX += x
            topCount++
            if (x < size / 2 - 2) upperLeft++ else if (x > size / 2 + 2) upperRight++
          } else {
            botSumX += x
            botCount++
          }
        }
      }

      if (topCount < 10 || botCount < 6) return null
      val topCx = topSumX / topCount
      val botCx = botSumX / botCount
      val shift = topCx - botCx

      when {
        shift >= 4.2f || (upperRight > upperLeft * 2 + 6 && shift > 2.2f) -> ManeuverType.RIGHT
        shift <= -4.2f || (upperLeft > upperRight * 2 + 6 && shift < -2.2f) -> ManeuverType.LEFT
        shift >= 2.2f -> ManeuverType.SLIGHT_RIGHT
        shift <= -2.2f -> ManeuverType.SLIGHT_LEFT
        abs(shift) < 1.6f -> ManeuverType.STRAIGHT
        else -> null
      }
    } catch (_: Throwable) {
      null
    } finally {
      bmp?.recycle()
    }
  }

  private fun parseDistanceOrNull(source: String): Pair<Int, String>? {
    if (source.isBlank()) return null
    val matcher = DIST_PATTERN.matcher(source)
    if (!matcher.find()) return null
    val rawNum = matcher.group(1)?.replace(",", ".")?.toDoubleOrNull() ?: return null
    val unit = matcher.group(2)?.lowercase(Locale.US) ?: "m"
    val meters =
      when (unit) {
        "km" -> (rawNum * 1000.0).toInt()
        "mi" -> (rawNum * 1609.34).toInt()
        "ft" -> (rawNum * 0.3048).toInt()
        else -> rawNum.toInt()
      }
    val label = "${matcher.group(1)} $unit"
    return meters.coerceAtLeast(0) to label
  }

  private fun extractStreetName(title: String, text: String, bigText: String): String {
    val primary = text.ifBlank { bigText }.ifBlank { title }
    val cleanPrimary =
      when {
        primary.contains("vào ") -> primary.substringAfter("vào ").trim()
        primary.contains("onto ") -> primary.substringAfter("onto ").trim()
        primary.contains("hướng về ") -> primary.substringAfter("hướng về ").trim()
        primary.contains("toward ") -> primary.substringAfter("toward ").trim()
        primary.contains(" - ") -> primary.substringAfter(" - ").trim()
        else -> primary
      }
    val fallbackTitle =
      when {
        title.contains("vào ") -> title.substringAfter("vào ").trim()
        title.contains("onto ") -> title.substringAfter("onto ").trim()
        title.contains(" - ") -> title.substringAfter(" - ").trim()
        else -> title
      }
    val chosen =
      if (cleanPrimary.isNotBlank() && !cleanPrimary.matches(Regex("^\\d+\\s*(phút|min).*$"))) {
        cleanPrimary
      } else {
        fallbackTitle
      }
    return chosen.ifBlank { "Đang dẫn đường" }
  }

  private fun extractEta(source: String): String {
    val matcher = ETA_PATTERN.matcher(source)
    return if (matcher.find()) matcher.group(1) ?: "--:--" else "--:--"
  }

  private fun extractRemainingDistance(source: String, fallback: String): String {
    val parts = source.split("·", "•", "-")
    val distPart =
      parts.firstOrNull { p ->
        p.contains("km", ignoreCase = true) || p.contains(" m", ignoreCase = true)
      }
    return distPart?.trim()?.ifBlank { fallback } ?: fallback
  }

  private fun findContinueAction(notification: Notification): PendingIntent? {
    val actions = notification.actions ?: return null
    for (action in actions) {
      val label = action.title?.toString()?.lowercase(Locale.getDefault()).orEmpty()
      if (label.contains("tiếp tục") || label.contains("continue") || label.contains("next")) {
        return action.actionIntent
      }
    }
    return null
  }
}
