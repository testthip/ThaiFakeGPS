package th.fakegps

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Foreground service ที่ส่งพิกัดปลอมเข้า provider gps / network (และ fused บน Android 12+)
 * ทุก 1 วินาที จนกว่าจะสั่งหยุด
 */
class MockLocationService : Service() {

    enum class Error { NOT_MOCK_APP, OUTSIDE_THAILAND, NO_LOCATION_PERMISSION, FAILED }

    fun interface Listener {
        fun onMockStateChanged(running: Boolean, error: Error?)
    }

    companion object {
        private const val TAG = "MockLocationService"
        const val ACTION_START = "th.fakegps.action.START"
        const val ACTION_STOP = "th.fakegps.action.STOP"
        private const val EXTRA_LAT = "lat"
        private const val EXTRA_LON = "lon"
        private const val CHANNEL_ID = "mock_location"
        private const val NOTIFICATION_ID = 7
        private const val INTERVAL_MS = 1000L

        @Volatile
        var isRunning = false
            private set

        @Volatile
        var currentLat = Double.NaN
            private set

        @Volatile
        var currentLon = Double.NaN
            private set

        /** ตั้งจาก Activity บน main thread เท่านั้น */
        var listener: Listener? = null

        /** เริ่มจำลอง หรือย้ายจุดถ้ากำลังจำลองอยู่ */
        fun start(context: Context, lat: Double, lon: Double) {
            val intent = Intent(context, MockLocationService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_LAT, lat)
                .putExtra(EXTRA_LON, lon)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MockLocationService::class.java))
        }

        fun errorMessage(context: Context, error: Error): String = context.getString(
            when (error) {
                Error.NOT_MOCK_APP -> R.string.err_not_mock_app
                Error.OUTSIDE_THAILAND -> R.string.outside_thailand
                Error.NO_LOCATION_PERMISSION -> R.string.need_location_permission
                Error.FAILED -> R.string.err_failed
            }
        )
    }

    private lateinit var lm: LocationManager
    private val handler = Handler(Looper.getMainLooper())
    private var activeProviders: List<String> = emptyList()
    private var lat = Double.NaN
    private var lon = Double.NaN

    private val tick = object : Runnable {
        override fun run() {
            if (!isRunning) return
            pushLocation()
            if (isRunning) handler.postDelayed(this, INTERVAL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        lm = getSystemService(LOCATION_SERVICE) as LocationManager
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            else -> finish(null) // ACTION_STOP จากปุ่มในแจ้งเตือน หรือระบบเรียกซ้ำโดยไม่มีคำสั่ง
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        val newLat = intent.getDoubleExtra(EXTRA_LAT, Double.NaN)
        val newLon = intent.getDoubleExtra(EXTRA_LON, Double.NaN)
        val valid = ThailandArea.contains(this, newLat, newLon)
        if (valid) {
            lat = newLat
            lon = newLon
        }

        // ถูกเรียกด้วย startForegroundService จึงต้องขึ้น foreground ทันทีทุกครั้ง
        if (!enterForeground()) {
            finish(Error.NO_LOCATION_PERMISSION)
            return
        }
        if (!valid) {
            if (isRunning) notifyState(true, Error.OUTSIDE_THAILAND) else finish(Error.OUTSIDE_THAILAND)
            return
        }

        currentLat = lat
        currentLon = lon
        if (!isRunning) {
            val error = addProviders()
            if (error != null) {
                finish(error)
                return
            }
            isRunning = true
            handler.post(tick)
        } else {
            pushLocation() // ย้ายจุดทันที ไม่ต้องรอรอบถัดไป
        }
        notifyState(true, null)
    }

    private fun enterForeground(): Boolean = try {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
        true
    } catch (e: Exception) {
        Log.e(TAG, "startForeground failed", e)
        false
    }

    private fun providerNames(): List<String> {
        val names = mutableListOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        if (Build.VERSION.SDK_INT >= 31) names.add(LocationManager.FUSED_PROVIDER)
        return names
    }

    private fun addProviders(): Error? {
        val added = mutableListOf<String>()
        for (name in providerNames()) {
            try {
                try {
                    lm.removeTestProvider(name)
                } catch (ignored: IllegalArgumentException) {
                    // ยังไม่เคยเป็น test provider
                }
                addTestProviderCompat(name)
                lm.setTestProviderEnabled(name, true)
                added.add(name)
            } catch (e: SecurityException) {
                Log.w(TAG, "not selected as mock location app", e)
                removeProviders(added)
                return Error.NOT_MOCK_APP
            } catch (e: Exception) {
                Log.w(TAG, "skip provider $name", e)
            }
        }
        if (added.isEmpty()) return Error.FAILED
        activeProviders = added
        return null
    }

    @Suppress("DEPRECATION")
    private fun addTestProviderCompat(name: String) {
        if (Build.VERSION.SDK_INT >= 31) {
            val props = ProviderProperties.Builder()
                .setHasAltitudeSupport(true)
                .setHasSpeedSupport(true)
                .setHasBearingSupport(true)
                .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                .setAccuracy(ProviderProperties.ACCURACY_FINE)
                .build()
            lm.addTestProvider(name, props)
        } else {
            lm.addTestProvider(
                name, false, false, false, false, true, true, true,
                Criteria.POWER_LOW, Criteria.ACCURACY_FINE
            )
        }
    }

    private fun pushLocation() {
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtimeNanos()
        for (name in activeProviders) {
            val loc = Location(name).apply {
                latitude = lat
                longitude = lon
                altitude = 5.0
                accuracy = 3f
                speed = 0f
                bearing = 0f
                time = now
                elapsedRealtimeNanos = elapsed
                verticalAccuracyMeters = 3f
                speedAccuracyMetersPerSecond = 0.1f
                bearingAccuracyDegrees = 1f
            }
            try {
                lm.setTestProviderLocation(name, loc)
            } catch (e: SecurityException) {
                Log.w(TAG, "mock location permission revoked", e)
                finish(Error.NOT_MOCK_APP)
                return
            } catch (e: Exception) {
                Log.w(TAG, "setTestProviderLocation($name) failed", e)
            }
        }
    }

    private fun removeProviders(names: List<String>) {
        for (name in names) {
            try {
                lm.removeTestProvider(name)
            } catch (e: Exception) {
                Log.w(TAG, "removeTestProvider($name) failed", e)
            }
        }
    }

    /** ล้างทุกอย่าง ให้ GPS จริงกลับมาทำงาน เรียกซ้ำได้ */
    private fun cleanup() {
        handler.removeCallbacks(tick)
        removeProviders(activeProviders)
        activeProviders = emptyList()
        isRunning = false
        currentLat = Double.NaN
        currentLon = Double.NaN
    }

    private fun finish(error: Error?) {
        cleanup()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        notifyState(false, error)
    }

    override fun onDestroy() {
        val wasRunning = isRunning
        cleanup()
        handler.removeCallbacksAndMessages(null)
        if (wasRunning) notifyState(false, null)
        super.onDestroy()
    }

    private fun notifyState(running: Boolean, error: Error?) {
        val l = listener
        if (l != null) {
            l.onMockStateChanged(running, error)
        } else if (error != null) {
            Toast.makeText(this, errorMessage(this, error), Toast.LENGTH_LONG).show()
        }
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW
        )
        channel.setShowBadge(false)
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, MockLocationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pin)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(formatLatLon(lat, lon))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.action_stop), stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}
