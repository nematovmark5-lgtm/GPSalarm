package com.example.gpsalarm

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

class LocationTrackingService : Service() {

    private lateinit var locationManager: LocationManager
    private lateinit var sharedPreferences: SharedPreferences
    private var locationListener: LocationListener? = null
    private var alarmTriggered = false
    private var serviceMediaPlayer: MediaPlayer? = null
    private var serviceVibrator: Vibrator? = null

    companion object {
        private const val TAG = "LocationTrackingService"
        private const val LOCATION_UPDATE_INTERVAL = 5000L
        private const val LOCATION_UPDATE_DISTANCE = 5f
        private const val NOTIFICATION_ID = 123
        private const val CHANNEL_ID = "location_tracking_channel"

        fun startService(context: Context) {
            try {
                Log.d(TAG, "🟢 Starting service...")
                val intent = Intent(context, LocationTrackingService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "❌ Error starting service: ${e.message}")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "🔴 Service created")

        sharedPreferences = getSharedPreferences("gps_alarm", MODE_PRIVATE)
        locationManager = getSystemService(LocationManager::class.java)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "🟢 Service started command")

        // ПРОВЕРЯЕМ КОМАНДУ ОСТАНОВКИ
        if (intent?.action == "STOP_ALARM") {
            Log.d(TAG, "🛑 Received STOP_ALARM command")
            stopAlarm()
            return START_STICKY
        }

        // Создаем уведомление и запускаем в foreground
        startForeground(NOTIFICATION_ID, createNotification())

        // Запускаем отслеживание местоположения
        startLocationTracking()

        // Возвращаем STICKY чтобы сервис перезапускался
        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "GPS Будильник",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setDescription("Отслеживает ваше местоположение для GPS будильника")
                setShowBadge(false)
            }

            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {
        val alarmActive = sharedPreferences.getBoolean("alarm_active", false)
        val alarmDescription = sharedPreferences.getString("alarm_description", "GPS будильник") ?: "GPS будильник"

        val contentText = if (alarmActive) {
            "🔴 Отслеживаю: $alarmDescription"
        } else {
            "🟢 Ожидание будильника..."
        }

        // Intent для открытия приложения при нажатии на уведомление
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("📍 GPS Будильник Активен")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun startLocationTracking() {
        try {
            Log.d(TAG, "📍 Starting location tracking...")

            if (ContextCompat.checkSelfPermission(
                    this,
                    android.Manifest.permission.ACCESS_FINE_LOCATION
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                Log.e(TAG, "❌ Location permission not granted")
                return
            }

            locationListener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    Log.d(TAG, "📍 New location: ${"%.6f".format(location.latitude)}, ${"%.6f".format(location.longitude)}")
                    checkAlarmProximity(location)
                }

                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {
                    Log.d(TAG, "✅ Provider enabled: $provider")
                }
                override fun onProviderDisabled(provider: String) {
                    Log.d(TAG, "❌ Provider disabled: $provider")
                }
            }

            // Запрашиваем обновления местоположения
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                LOCATION_UPDATE_INTERVAL,
                LOCATION_UPDATE_DISTANCE,
                locationListener!!
            )

            locationManager.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                LOCATION_UPDATE_INTERVAL,
                LOCATION_UPDATE_DISTANCE,
                locationListener!!
            )

            Log.d(TAG, "✅ Location tracking started successfully")

            // Проверяем последнее известное местоположение
            getLastKnownLocation()

        } catch (e: SecurityException) {
            Log.e(TAG, "❌ Security exception: ${e.message}")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error starting location tracking: ${e.message}")
        }
    }

    private fun getLastKnownLocation() {
        try {
            if (ContextCompat.checkSelfPermission(
                    this,
                    android.Manifest.permission.ACCESS_FINE_LOCATION
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                return
            }

            var location: Location? = null

            // Пробуем получить последнее известное местоположение
            location = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)

            location?.let {
                Log.d(TAG, "📌 Last known location: ${it.latitude}, ${it.longitude}")
                checkAlarmProximity(it)
            }

        } catch (e: Exception) {
            Log.e(TAG, "❌ Error getting last known location: ${e.message}")
        }
    }

    private fun checkAlarmProximity(currentLocation: Location) {
        try {
            val isAlarmActive = sharedPreferences.getBoolean("alarm_active", false)

            if (!isAlarmActive) {
                // ЕСЛИ БУДИЛЬНИК ВЫКЛЮЧЕН В НАСТРОЙКАХ - ОСТАНАВЛИВАЕМ
                if (alarmTriggered) {
                    Log.d(TAG, "🛑 Alarm disabled in settings, stopping...")
                    stopAlarm()
                }
                return
            }

            val alarmLat = sharedPreferences.getFloat("alarm_latitude", 0f).toDouble()
            val alarmLon = sharedPreferences.getFloat("alarm_longitude", 0f).toDouble()
            val alarmRadius = sharedPreferences.getFloat("alarm_radius", 100f).toDouble()
            val alarmDescription = sharedPreferences.getString("alarm_description", "GPS будильник") ?: "GPS будильник"

            if (alarmLat == 0.0 && alarmLon == 0.0) {
                Log.d(TAG, "❌ No alarm coordinates set")
                return
            }

            val alarmLocation = Location("alarm").apply {
                latitude = alarmLat
                longitude = alarmLon
            }

            val distance = currentLocation.distanceTo(alarmLocation)
            Log.d(TAG, "📏 Distance to alarm: ${"%.1f".format(distance)}m / Radius: ${"%.0f".format(alarmRadius)}m")

            // Если вошли в зону и будильник еще не сработал
            if (distance <= alarmRadius && !alarmTriggered) {
                Log.d(TAG, "🚨 🚨 🚨 ENTERED ALARM ZONE! Triggering alarm...")
                alarmTriggered = true
                triggerAlarm(alarmDescription)
            }

        } catch (e: Exception) {
            Log.e(TAG, "❌ Error checking alarm proximity: ${e.message}")
        }
    }

    private fun triggerAlarm(description: String) {
        try {
            Log.d(TAG, "🔔 ALARM TRIGGERED: $description")

            // 1. ЗАПУСКАЕМ ЗВУК И ВИБРАЦИЮ НЕПОСРЕДСТВЕННО В СЕРВИСЕ
            startAlarmSoundAndVibration()

            // 2. Создаем уведомление
            createAlarmNotification(description)

            // 3. Запускаем активность
            val alarmIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("START_ALARM", true)
                putExtra("ALARM_DESCRIPTION", description)
                putExtra("AUTO_TRIGGERED", true)
                putExtra("FROM_SERVICE", true)
            }

            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                alarmIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            pendingIntent.send()

            Log.d(TAG, "📱 Activity started from service")

        } catch (e: Exception) {
            Log.e(TAG, "❌ Error triggering alarm: ${e.message}")
        }
    }

    // МЕТОД ДЛЯ ОСТАНОВКИ БУДИЛЬНИКА
    fun stopAlarm() {
        try {
            Log.d(TAG, "🛑 Stopping alarm from service")
            alarmTriggered = false
            stopAlarmSoundAndVibration()

            // Обновляем уведомление
            updateNotification()

        } catch (e: Exception) {
            Log.e(TAG, "❌ Error stopping alarm: ${e.message}")
        }
    }

    // МЕТОД ДЛЯ ОБНОВЛЕНИЯ УВЕДОМЛЕНИЯ
    private fun updateNotification() {
        try {
            val notification = createNotification()
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.notify(NOTIFICATION_ID, notification)
            Log.d(TAG, "📢 Notification updated")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error updating notification: ${e.message}")
        }
    }

    private fun startAlarmSoundAndVibration() {
        try {
            Log.d(TAG, "🔊 Starting alarm sound and vibration in service")

            // ВИБРАЦИЯ в сервисе
            try {
                serviceVibrator = getSystemService(Vibrator::class.java)
                if (serviceVibrator != null) {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        val vibrationEffect = VibrationEffect.createWaveform(
                            longArrayOf(1000, 1000), // Вкл 1 сек, Выкл 1 сек
                            intArrayOf(255, 0), // Макс амплитуда, потом 0
                            0 // Повторять бесконечно
                        )
                        serviceVibrator?.vibrate(vibrationEffect)
                    } else {
                        // Паттерн вибрации для старых версий
                        serviceVibrator?.vibrate(longArrayOf(1000, 1000), 0)
                    }
                    Log.d(TAG, "📳 Vibration started in service")
                }
            } catch (e: Exception) {
                Log.e(TAG, "❌ Error with vibration in service: ${e.message}")
            }

            // ЗВУК в сервисе
            try {
                serviceMediaPlayer?.release()

                val alarmUri = android.provider.Settings.System.DEFAULT_ALARM_ALERT_URI
                serviceMediaPlayer = MediaPlayer().apply {
                    setDataSource(this@LocationTrackingService, alarmUri)
                    setAudioStreamType(android.media.AudioManager.STREAM_ALARM)
                    isLooping = true
                    setVolume(1.0f, 1.0f)
                    setOnPreparedListener {
                        start()
                        Log.d(TAG, "🔊 Alarm sound STARTED in service")
                    }
                    setOnErrorListener { mp, what, extra ->
                        Log.e(TAG, "❌ MediaPlayer error: $what, $extra")
                        true
                    }
                    prepareAsync() // Используем асинхронную подготовку
                }

            } catch (e: Exception) {
                Log.e(TAG, "❌ Error playing alarm sound in service: ${e.message}")
            }

        } catch (e: Exception) {
            Log.e(TAG, "❌ Error in startAlarmSoundAndVibration: ${e.message}")
        }
    }

    private fun createAlarmNotification(description: String) {
        try {
            val alarmIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("START_ALARM", true)
                putExtra("ALARM_DESCRIPTION", description)
                putExtra("AUTO_TRIGGERED", true)
                putExtra("FROM_SERVICE", true)
            }
            val pendingIntent = PendingIntent.getActivity(this, 0, alarmIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

            val notificationBuilder = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("🚨 GPS БУДИЛЬНИК!")
                .setContentText("Вы в зоне: $description")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setDefaults(NotificationCompat.DEFAULT_ALL)

            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.notify(124, notificationBuilder.build())

            Log.d(TAG, "📢 Alarm notification created")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error creating alarm notification: ${e.message}")
        }
    }

    private fun stopLocationTracking() {
        try {
            locationListener?.let {
                locationManager.removeUpdates(it)
                locationListener = null
            }
            Log.d(TAG, "📍 Location tracking stopped")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error stopping location tracking: ${e.message}")
        }
    }

    // МЕТОД ДЛЯ ОСТАНОВКИ ЗВУКА И ВИБРАЦИИ
    private fun stopAlarmSoundAndVibration() {
        try {
            Log.d(TAG, "🔇 Stopping alarm sound and vibration")

            // Останавливаем звук
            serviceMediaPlayer?.let {
                if (it.isPlaying) {
                    it.stop()
                }
                it.release()
            }
            serviceMediaPlayer = null

            // Останавливаем вибрацию
            serviceVibrator?.cancel()

            Log.d(TAG, "🔇 Alarm sound and vibration stopped")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error stopping alarm sound and vibration: ${e.message}")
        }
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "🔴 Service destroyed")

        stopLocationTracking()
        stopAlarmSoundAndVibration()

        // Автоматически перезапускаем сервис если будильник активен
        if (sharedPreferences.getBoolean("alarm_active", false)) {
            Log.d(TAG, "🔄 Auto-restarting service in 5 seconds...")
            Thread {
                Thread.sleep(5000)
                try {
                    startService(Intent(this, LocationTrackingService::class.java))
                } catch (e: Exception) {
                    Log.e(TAG, "❌ Error auto-restarting service: ${e.message}")
                }
            }.start()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.d(TAG, "📱 Task removed from recent apps")

        // Перезапускаем сервис если задача удалена из списка недавних
        if (sharedPreferences.getBoolean("alarm_active", false)) {
            Log.d(TAG, "🔄 Restarting service after task removal...")
            val restartService = Intent(applicationContext, LocationTrackingService::class.java)
            restartService.setPackage(packageName)
            startService(restartService)
        }
    }
}