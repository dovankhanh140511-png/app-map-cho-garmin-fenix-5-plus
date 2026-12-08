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
import kotlin.math.roundToInt

class HudNavigationService : Service() {
  companion object {
    private const val CHANNEL_ID = "fenix_hud_nav_channel"
    private const val NOTIF_ID = 5001
    private const val STATIONARY_SPEED_THRESHOLD_KMH = 3
    private const val STATIONARY_INTERVAL_MS = 5000L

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
  private var lastBearingDeg: Float = 0f
  private var lastDispatchMs: Long = 0L
  private var lastDispatchedManeuverCode: Int = -1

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
    startLocationUpdates()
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

  private fun startLocationUpdates() {
    val hasFine =
      ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    val hasCoarse =
      ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    if (!hasFine && !hasCoarse) return

    try {
      val client = LocationServices.getFusedLocationProviderClient(this)
      fusedClient = client
      val request =
        LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
          .setMinUpdateIntervalMillis(900L)
          .build()
      client.requestLocationUpdates(request, fusedCallback, Looper.getMainLooper())
    } catch (_: Throwable) {
      // Fallback to Android LocationManager on devices without Play Services
      try {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        locationManager = lm
        lm.requestLocationUpdates(
          LocationManager.GPS_PROVIDER,
          1000L,
          1f,
          legacyListener,
          Looper.getMainLooper(),
        )
      } catch (_: Throwable) {
      }
    }
  }

  private fun handleNewLocation(location: Location) {
    val speedKmh =
      if (location.hasSpeed()) (location.speed * 3.6f).roundToInt().coerceAtLeast(0) else 0

    // Freeze bearing when speed <= 3 km/h to prevent map spinning at red lights
    if (speedKmh > STATIONARY_SPEED_THRESHOLD_KMH && location.hasBearing()) {
      lastBearingDeg = location.bearing
    }

    val now = System.currentTimeMillis()
    val settings = NavStateBus.settings.value
    val activeManeuverCode = NavStateBus.telemetry.value.maneuver.code
    val maneuverChanged = activeManeuverCode != lastDispatchedManeuverCode

    // Adaptive Rate: configured interval (1-3s) while moving or maneuver changed, 5s when stationary
    val requiredIntervalMs =
      if (speedKmh > STATIONARY_SPEED_THRESHOLD_KMH || maneuverChanged) {
        settings.updateIntervalSeconds.coerceIn(1, 3) * 1000L
      } else {
        STATIONARY_INTERVAL_MS
      }

    if (now - lastDispatchMs >= requiredIntervalMs) {
      lastDispatchMs = now
      lastDispatchedManeuverCode = activeManeuverCode
      NavStateBus.updateGpsAndRoads(
        lat = location.latitude,
        lon = location.longitude,
        speedKmh = speedKmh,
        bearingDeg = lastBearingDeg,
      )
    }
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
