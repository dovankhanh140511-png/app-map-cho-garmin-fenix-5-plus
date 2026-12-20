package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlin.math.abs
import kotlin.math.roundToInt

class HudNavigationService : Service() {
  companion object {
    private const val CHANNEL_ID = "fenix_hud_nav_channel"
    private const val NOTIF_ID = 5001
    private const val STATIONARY_SPEED_THRESHOLD_KMH = 3
    private const val STATIONARY_INTERVAL_MS = 5000L
    private const val MIN_DISPLACEMENT_BEARING_METERS = 2.5f

    fun start(context: Context) {
      val intent = Intent(context, HudNavigationService::class.java)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, HudNavigationService::class.java))
    }
  }

  private var fusedClient: FusedLocationProviderClient? = null
  private var locationManager: LocationManager? = null

  private var lastValidBearingLocation: Location? = null
  private var lastBearingDeg: Float = 0f
  private var lastDispatchedBearingDeg: Float = 0f
  private var hasInitialBearing: Boolean = false
  private var lastDispatchMs: Long = 0L
  private var lastDispatchedManeuverCode: Int = -1
  private var isHighPowerGps: Boolean = true
  private var consecutiveStationaryFixes: Int = 0

  private val fusedCallback =
    object : LocationCallback() {
      override fun onLocationResult(result: LocationResult) {
        val loc = result.lastLocation ?: return
        handleNewLocation(loc)
      }
    }

  private val legacyListener =
    LocationListener { loc -> handleNewLocation(loc) }

  override fun onCreate() {
    super.onCreate()
    NavStateBus.ensureInitialized(applicationContext)
    createNotificationChannel()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    startForeground(NOTIF_ID, buildForegroundNotification())
    NavStateBus.setLiveTrackingActive(true)
    isHighPowerGps = true
    consecutiveStationaryFixes = 0
    startLocationUpdates(highAccuracy = true)
    return START_STICKY
  }

  override fun onDestroy() {
    super.onDestroy()
    NavStateBus.setLiveTrackingActive(false)
    try {
      fusedClient?.removeLocationUpdates(fusedCallback)
    } catch (_: Throwable) {
    }
    try {
      locationManager?.removeUpdates(legacyListener)
    } catch (_: Throwable) {
    }
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun startLocationUpdates(highAccuracy: Boolean) {
    val hasFine =
      ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    val hasCoarse =
      ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    if (!hasFine && !hasCoarse) return

    try {
      val client = fusedClient ?: LocationServices.getFusedLocationProviderClient(this).also { fusedClient = it }
      client.removeLocationUpdates(fusedCallback)
      val request =
        if (highAccuracy) {
          LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(800L)
            .setMinUpdateDistanceMeters(1.5f)
            .build()
        } else {
          LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 5000L)
            .setMinUpdateIntervalMillis(3500L)
            .setMinUpdateDistanceMeters(4f)
            .build()
        }
      client.requestLocationUpdates(request, fusedCallback, Looper.getMainLooper())
      // Check lastLocation immediately, or grab a fast balanced one-shot fix if lastLocation is null
      try {
        client.lastLocation.addOnSuccessListener { loc ->
          if (loc != null) {
            handleNewLocation(loc)
          } else {
            client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
              .addOnSuccessListener { quickLoc ->
                if (quickLoc != null) {
                  handleNewLocation(quickLoc)
                }
              }
          }
        }
      } catch (_: Throwable) {
      }
    } catch (_: Throwable) {
      // Fallback to Android LocationManager on devices without Play Services
      try {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        locationManager = lm
        lm.requestLocationUpdates(
          LocationManager.GPS_PROVIDER,
          if (highAccuracy) 1000L else 5000L,
          if (highAccuracy) 1.5f else 4f,
          legacyListener,
          Looper.getMainLooper(),
        )
        val cached =
          lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        if (cached != null) handleNewLocation(cached)
      } catch (_: Throwable) {
      }
    }
  }

  private fun handleNewLocation(location: Location) {
    val speedKmh =
      if (location.hasSpeed()) (location.speed * 3.6f).roundToInt().coerceAtLeast(0) else 0

    // Adaptive GPS power profile: save battery when parked/waiting at red lights
    if (speedKmh <= STATIONARY_SPEED_THRESHOLD_KMH) {
      consecutiveStationaryFixes++
      if (isHighPowerGps && consecutiveStationaryFixes >= 4) {
        isHighPowerGps = false
        startLocationUpdates(highAccuracy = false)
      }
    } else {
      consecutiveStationaryFixes = 0
      if (!isHighPowerGps) {
        isHighPowerGps = true
        startLocationUpdates(highAccuracy = true)
      }
    }

    // Compute displacement bearing whenever the rider moved >= 2.5m (works even when hasBearing() is false)
    var displacementBearing: Float? = null
    val prevAnchor = lastValidBearingLocation
    if (prevAnchor == null) {
      lastValidBearingLocation = location
    } else if (prevAnchor.distanceTo(location) >= MIN_DISPLACEMENT_BEARING_METERS) {
      displacementBearing = (prevAnchor.bearingTo(location) + 360f) % 360f
      lastValidBearingLocation = location
    }

    val rawTargetBearing: Float? =
      when {
        speedKmh > STATIONARY_SPEED_THRESHOLD_KMH && location.hasBearing() -> location.bearing
        displacementBearing != null -> displacementBearing
        location.hasBearing() -> location.bearing
        else -> null
      }

    if (rawTargetBearing != null) {
      val normalized = ((rawTargetBearing % 360f) + 360f) % 360f
      lastBearingDeg =
        if (!hasInitialBearing) {
          hasInitialBearing = true
          normalized
        } else {
          blendBearing(lastBearingDeg, normalized, 0.60f)
        }
    }

    val now = System.currentTimeMillis()
    val settings = NavStateBus.settings.value
    val activeManeuverCode = NavStateBus.telemetry.value.maneuver.code
    val maneuverChanged = activeManeuverCode != lastDispatchedManeuverCode
    val sharpHeadingChange =
      speedKmh > STATIONARY_SPEED_THRESHOLD_KMH &&
        absAngleDiff(lastBearingDeg, lastDispatchedBearingDeg) >= 8f &&
        (now - lastDispatchMs >= 400L)

    val isFirstDispatch = (lastDispatchMs == 0L)

    // Adaptive Rate: configured interval (1-3s) while moving or maneuver/turn changed, 5s when stationary
    val requiredIntervalMs =
      if (speedKmh > STATIONARY_SPEED_THRESHOLD_KMH || maneuverChanged) {
        settings.updateIntervalSeconds.coerceIn(1, 3) * 1000L
      } else {
        STATIONARY_INTERVAL_MS
      }

    if (isFirstDispatch || now - lastDispatchMs >= requiredIntervalMs || sharpHeadingChange) {
      lastDispatchMs = now
      lastDispatchedManeuverCode = activeManeuverCode
      lastDispatchedBearingDeg = lastBearingDeg
      NavStateBus.updateGpsAndRoads(
        lat = location.latitude,
        lon = location.longitude,
        speedKmh = speedKmh,
        bearingDeg = lastBearingDeg,
      )
    }
  }

  private fun blendBearing(currentDeg: Float, targetDeg: Float, alpha: Float): Float {
    var diff = (targetDeg - currentDeg) % 360f
    if (diff > 180f) diff -= 360f
    if (diff < -180f) diff += 360f
    return ((currentDeg + diff * alpha) % 360f + 360f) % 360f
  }

  private fun absAngleDiff(a: Float, b: Float): Float {
    var diff = (a - b) % 360f
    if (diff > 180f) diff -= 360f
    if (diff < -180f) diff += 360f
    return abs(diff)
  }

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel =
        NotificationChannel(
          CHANNEL_ID,
          getString(R.string.nav_service_channel_name),
          NotificationManager.IMPORTANCE_LOW,
        ).apply {
          description = getString(R.string.nav_service_channel_desc)
        }
      val mgr = getSystemService(NotificationManager::class.java)
      mgr?.createNotificationChannel(channel)
    }
  }

  private fun buildForegroundNotification(): Notification {
    val openIntent = Intent(this, MainActivity::class.java)
    val pi =
      PendingIntent.getActivity(
        this,
        0,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle(getString(R.string.nav_service_title))
      .setContentText(getString(R.string.nav_service_text))
      .setContentIntent(pi)
      .setOngoing(true)
      .build()
  }
}
