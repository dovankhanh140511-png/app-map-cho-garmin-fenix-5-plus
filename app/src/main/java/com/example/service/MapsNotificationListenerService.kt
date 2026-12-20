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
import com.google.android.gms.location.LocationServices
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
    // Immediately pick up an already-running Google Maps navigation notification
    try {
      val active = activeNotifications ?: emptyArray()
      val mapsNotif =
        active.firstOrNull {
          it.packageName == MAPS_PACKAGE &&
            (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 &&
            (it.isOngoing || it.notification.category == Notification.CATEGORY_NAVIGATION)
        } ?: active.firstOrNull {
          it.packageName == MAPS_PACKAGE &&
            (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0
        }
      if (mapsNotif != null) {
        processMapsNotification(mapsNotif, forceLog = true)
      }
    } catch (_: Throwable) {
    }
  }

  override fun onNotificationPosted(sbn: StatusBarNotification?) {
    if (sbn == null || sbn.packageName != MAPS_PACKAGE) return
    processMapsNotification(sbn, forceLog = false)
  }

  private fun processMapsNotification(sbn: StatusBarNotification, forceLog: Boolean) {
    val notification = sbn.notification ?: return
    if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
    val extras = notification.extras ?: return

    val textLines =
      extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        ?.joinToString(" · ") { it.toString().trim() }
        .orEmpty()
    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
    val titleBig = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim().orEmpty()
    val text =
      extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        .ifBlank { textLines }
    val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
    val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
    val infoText = extras.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString()?.trim().orEmpty()

    if (title.isBlank() && text.isBlank() && bigText.isBlank() && subText.isBlank()) return

    val parsedDist =
      parseDistanceOrNull(title)
        ?: parseDistanceOrNull(text)
        ?: parseDistanceOrNull(bigText)
        ?: parseDistanceOrNull(subText)
        ?: parseDistanceOrNull(infoText)

    val combined = "$title $titleBig $text $bigText $subText".lowercase(Locale.getDefault())
    val isNavContext =
      sbn.isOngoing ||
        notification.category == Notification.CATEGORY_NAVIGATION ||
        parsedDist != null ||
        hasManeuverKeyword(combined)

    // Ignore background non-navigation alerts (offline map downloads, location sharing, etc.)
    if (!isNavContext) return

    ensureLiveTrackingStarted()

    var maneuver = detectManeuverFromMapsTexts(title, titleBig, text, bigText, combined)
    var sourceTag = "TXT"
    if (maneuver == ManeuverType.STRAIGHT) {
      classifyNotificationArrowIcon(notification)?.let { iconManeuver ->
        maneuver = iconManeuver
        sourceTag = "ICON"
      }
    }

    val (distMeters, distLabel) = parsedDist ?: (100 to "100 m")
    val streetName = extractStreetName(title, text, bigText)
    val eta = extractEta("$subText $infoText $text")
    val remaining = extractRemainingDistance("$subText $infoText $text", distLabel)
    val continueAction = findContinueAction(notification)

    val now = System.currentTimeMillis()
    val sig = "${maneuver.code}|$distMeters|$streetName"
    if (!forceLog && sig == lastNotifSig && (now - lastNotifSentMs) < 400L) {
      return
    }
    lastNotifSig = sig
    lastNotifSentMs = now

    if (forceLog || now - lastMapsLogMs > 4000L) {
      lastMapsLogMs = now
      NavStateBus.connectIqBridge.logDiagnostic(
        "MAPS",
        "Maps($sourceTag): ${maneuver.name} $distLabel | $streetName",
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

  private fun hasManeuverKeyword(lowerText: String): Boolean {
    return detectManeuver(lowerText) != ManeuverType.STRAIGHT ||
      lowerText.contains("đi thẳng") ||
      lowerText.contains("tiếp tục") ||
      lowerText.contains("continue") ||
      lowerText.contains("head ")
  }

  private fun detectManeuverFromMapsTexts(
    title: String,
    titleBig: String,
    text: String,
    bigText: String,
    combinedLower: String,
  ): ManeuverType {
    // Check maneuver verb prefix before street separators ("vào", "onto", "trên", "on") first
    // so street names containing directional words cannot override the actual maneuver.
    val primaryInstruction =
      listOf(text, bigText, title, titleBig)
        .filter { it.isNotBlank() }
        .joinToString(" ")
        .lowercase(Locale.getDefault())

    val verbPrefix =
      primaryInstruction
        .substringBefore(" vào ")
        .substringBefore(" onto ")
        .substringBefore(" trên ")
        .substringBefore(" on ")

    val prefixMatch = detectManeuver(verbPrefix)
    if (prefixMatch != ManeuverType.STRAIGHT) return prefixMatch
    return detectManeuver(combinedLower)
  }

  private fun detectManeuver(lowerText: String): ManeuverType {
    return when {
      lowerText.contains("vòng xuyến") ||
        lowerText.contains("vòng xoay") ||
        lowerText.contains("bùng binh") ||
        lowerText.contains("lối ra thứ") ||
        lowerText.contains("roundabout") ||
        lowerText.contains("rotary") -> ManeuverType.ROUNDABOUT

      lowerText.contains("quay đầu") ||
        lowerText.contains("quay xe") ||
        lowerText.contains("vòng lại") ||
        lowerText.contains("lộn lại") ||
        lowerText.contains("u-turn") ||
        lowerText.contains("make a u") -> ManeuverType.U_TURN

      lowerText.contains("chếch sang phải") ||
        lowerText.contains("chếch phải") ||
        lowerText.contains("rẽ nhẹ phải") ||
        lowerText.contains("quẹo nhẹ phải") ||
        lowerText.contains("giữ bên phải") ||
        lowerText.contains("đi bên phải") ||
        lowerText.contains("slight right") ||
        lowerText.contains("keep right") ||
        lowerText.contains("bear right") -> ManeuverType.SLIGHT_RIGHT

      lowerText.contains("chếch sang trái") ||
        lowerText.contains("chếch trái") ||
        lowerText.contains("rẽ nhẹ trái") ||
        lowerText.contains("quẹo nhẹ trái") ||
        lowerText.contains("giữ bên trái") ||
        lowerText.contains("đi bên trái") ||
        lowerText.contains("slight left") ||
        lowerText.contains("keep left") ||
        lowerText.contains("bear left") -> ManeuverType.SLIGHT_LEFT

      lowerText.contains("rẽ phải") ||
        lowerText.contains("quẹo phải") ||
        lowerText.contains("ngoặt phải") ||
        lowerText.contains("sang phải") ||
        lowerText.contains("về bên phải") ||
        lowerText.contains("turn right") ||
        lowerText.contains("sharp right") -> ManeuverType.RIGHT

      lowerText.contains("rẽ trái") ||
        lowerText.contains("quẹo trái") ||
        lowerText.contains("ngoặt trái") ||
        lowerText.contains("sang trái") ||
        lowerText.contains("về bên trái") ||
        lowerText.contains("turn left") ||
        lowerText.contains("sharp left") -> ManeuverType.LEFT

      lowerText.contains("đã đến") ||
        lowerText.contains("điểm đến") ||
        lowerText.contains("đến nơi") ||
        lowerText.contains("arrived") ||
        lowerText.contains("destination") -> ManeuverType.DESTINATION

      else -> ManeuverType.STRAIGHT
    }
  }

  private fun classifyNotificationArrowIcon(notification: Notification): ManeuverType? {
    val icons = listOfNotNull(notification.getLargeIcon(), notification.smallIcon)
    for (icon in icons) {
      val result = classifyIconDrawable(icon)
      if (result != null) return result
    }
    return null
  }

  private fun classifyIconDrawable(icon: android.graphics.drawable.Icon): ManeuverType? {
    var bmp: Bitmap? = null
    return try {
      val drawable = icon.loadDrawable(this) ?: return null
      val size = 32
      val created = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
      bmp = created
      val canvas = Canvas(created)
      drawable.setBounds(0, 0, size, size)
      drawable.draw(canvas)

      val cornerAlpha = Color.alpha(created.getPixel(1, 1))
      var opaqueCount = 0
      var brightCount = 0
      val innerTotal = (size - 4) * (size - 4)

      for (y in 2 until size - 2) {
        for (x in 2 until size - 2) {
          val px = created.getPixel(x, y)
          val alpha = Color.alpha(px)
          if (alpha > 96) {
            opaqueCount++
            val lum =
              (Color.red(px) * 299 + Color.green(px) * 587 + Color.blue(px) * 114) / 1000
            if (lum > 185) brightCount++
          }
        }
      }

      // Google Maps often renders a white turn arrow inside a green circle/rounded badge
      // (whose corners have alpha=0). If opaque pixels fill most of the box, classify ONLY the bright arrow pixels!
      val mode =
        when {
          brightCount >= 12 && brightCount < (opaqueCount * 0.72f) -> 0 // bright arrow on colored/dark badge
          cornerAlpha < 64 && opaqueCount < (innerTotal * 0.58f) -> 1 // transparent vector silhouette
          else -> 2 // dark arrow on light background
        }

      var topSumX = 0f
      var topCount = 0
      var botSumX = 0f
      var botCount = 0
      var upperLeft = 0
      var upperRight = 0
      var botLeft = 0
      var botCenter = 0
      var botRight = 0

      for (y in 2 until size - 2) {
        for (x in 2 until size - 2) {
          val px = created.getPixel(x, y)
          val alpha = Color.alpha(px)
          val lum = (Color.red(px) * 299 + Color.green(px) * 587 + Color.blue(px) * 114) / 1000
          val isFg =
            when (mode) {
              0 -> alpha > 128 && lum > 185
              1 -> alpha > 96
              else -> alpha > 128 && lum < 105
            }
          if (!isFg) continue

          if (y < size / 2) {
            topSumX += x
            topCount++
            if (x < size / 2 - 2) upperLeft++ else if (x > size / 2 + 2) upperRight++
          } else {
            botSumX += x
            botCount++
            when {
              x < size / 2 - 3 -> botLeft++
              x > size / 2 + 3 -> botRight++
              else -> botCenter++
            }
          }
        }
      }

      if (topCount < 8 || botCount < 5) return null
      val topCx = topSumX / topCount
      val botCx = botSumX / botCount
      val shift = topCx - botCx

      when {
        // U-turn has two distinct parallel legs in bottom half with a clear middle gap
        botLeft >= 6 && botRight >= 6 && botCenter <= 3 -> ManeuverType.U_TURN
        shift >= 3.8f || (upperRight > upperLeft * 2 + 5 && shift > 1.9f) -> ManeuverType.RIGHT
        shift <= -3.8f || (upperLeft > upperRight * 2 + 5 && shift < -1.9f) -> ManeuverType.LEFT
        shift >= 1.9f -> ManeuverType.SLIGHT_RIGHT
        shift <= -1.9f -> ManeuverType.SLIGHT_LEFT
        abs(shift) < 1.5f -> ManeuverType.STRAIGHT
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
    val candidates = listOf(text, bigText, title).filter { it.isNotBlank() }
    for (raw in candidates) {
      val stripped =
        when {
          raw.contains("vào ", ignoreCase = true) -> raw.substringAfter("vào ", raw)
          raw.contains("onto ", ignoreCase = true) -> raw.substringAfter("onto ", raw)
          raw.contains("trên ", ignoreCase = true) -> raw.substringAfter("trên ", raw)
          raw.contains("hướng về ", ignoreCase = true) -> raw.substringAfter("hướng về ", raw)
          raw.contains("toward ", ignoreCase = true) -> raw.substringAfter("toward ", raw)
          raw.contains(" - ") -> raw.substringAfter(" - ")
          else -> raw
        }.substringBefore(" · ")
          .substringBefore(" • ")
          .substringBefore("\n")
          .trim()

      val isOnlyDistOrEta =
        stripped.matches(Regex("^\\d+(?:[.,]\\d+)?\\s*(m|km|mi|ft|phút|giờ|min|hr|h).*$", RegexOption.IGNORE_CASE))
      if (stripped.isNotBlank() && !isOnlyDistOrEta) {
        return stripped
      }
    }
    return "Đang dẫn đường"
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
