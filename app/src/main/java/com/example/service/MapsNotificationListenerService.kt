package com.example.service

import android.app.Notification
import android.app.PendingIntent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.domain.model.ManeuverType
import java.util.Locale
import java.util.regex.Pattern

class MapsNotificationListenerService : NotificationListenerService() {
  companion object {
    private const val MAPS_PACKAGE = "com.google.android.apps.maps"
    private val DIST_PATTERN =
      Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(m|km|mi|ft)\\b", Pattern.CASE_INSENSITIVE)
    private val ETA_PATTERN = Pattern.compile("(\\d{1,2}:\\d{2})")
  }

  override fun onCreate() {
    super.onCreate()
    NavStateBus.ensureInitialized(applicationContext)
  }

  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    if (sbn == null || sbn.packageName != MAPS_PACKAGE) return
    val notification = sbn.notification ?: return
    val extras = notification.extras ?: return

    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
    val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
    val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
    val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()

    if (title.isBlank() && text.isBlank()) return

    val combined = "$title $text $bigText".lowercase(Locale.getDefault())
    val maneuver = detectManeuver(combined)
    val (distMeters, distLabel) = parseDistance(title.ifBlank { text })
    val streetName = extractStreetName(title, text)
    val eta = extractEta(subText.ifBlank { text })
    val remaining = extractRemainingDistance(subText.ifBlank { text }, distLabel)
    val continueAction = findContinueAction(notification)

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

  private fun detectManeuver(lowerText: String): ManeuverType {
    return when {
      lowerText.contains("vòng xuyến") ||
        lowerText.contains("vòng xoay") ||
        lowerText.contains("roundabout") ||
        lowerText.contains("rotary") -> ManeuverType.ROUNDABOUT

      lowerText.contains("quay đầu") ||
        lowerText.contains("u-turn") ||
        lowerText.contains("make a u") -> ManeuverType.U_TURN

      lowerText.contains("chếch sang phải") ||
        lowerText.contains("rẽ nhẹ phải") ||
        lowerText.contains("slight right") ||
        lowerText.contains("keep right") -> ManeuverType.SLIGHT_RIGHT

      lowerText.contains("chếch sang trái") ||
        lowerText.contains("rẽ nhẹ trái") ||
        lowerText.contains("slight left") ||
        lowerText.contains("keep left") -> ManeuverType.SLIGHT_LEFT

      lowerText.contains("rẽ phải") || lowerText.contains("turn right") -> ManeuverType.RIGHT
      lowerText.contains("rẽ trái") || lowerText.contains("turn left") -> ManeuverType.LEFT

      lowerText.contains("đã đến") ||
        lowerText.contains("điểm đến") ||
        lowerText.contains("arrived") ||
        lowerText.contains("destination") -> ManeuverType.DESTINATION

      else -> ManeuverType.STRAIGHT
    }
  }

  private fun parseDistance(source: String): Pair<Int, String> {
    val matcher = DIST_PATTERN.matcher(source)
    if (!matcher.find()) return 100 to "100 m"
    val rawNum = matcher.group(1)?.replace(",", ".")?.toDoubleOrNull() ?: 100.0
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

  private fun extractStreetName(title: String, text: String): String {
    val candidate =
      when {
        text.isNotBlank() && !text.contains("min") && !text.contains("phút") -> text
        title.contains(" - ") -> title.substringAfter(" - ").trim()
        title.contains("vào ") -> title.substringAfter("vào ").trim()
        title.contains("onto ") -> title.substringAfter("onto ").trim()
        else -> title
      }
    return candidate.ifBlank { "Đang dẫn đường" }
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
