package com.example.gpsalarm

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import kotlin.math.cos
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private lateinit var mapView: MapView
    private lateinit var statusText: TextView
    private lateinit var removeAlarmZoneButton: Button
    private lateinit var stopAlarmButton: Button
    private lateinit var alarmDescriptionText: TextView
    private lateinit var myLocationOverlay: MyLocationNewOverlay
    private lateinit var locationManager: LocationManager
    private lateinit var audioManager: AudioManager

    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var isAlarmActive = false
    private var isAutoTriggered = false

    private var alarmCenter: GeoPoint? = null
    private var alarmRadius: Double = 300.0
    private var alarmDescription: String = "GPS будильник"
    private var alarmCircle: Polygon? = null

    companion object {
        private const val TAG = "GPSAlarm"
        private const val LOCATION_PERMISSION_REQUEST = 100
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d(TAG, "onCreate started")

        // ВКЛЮЧАЕМ ЭКРАН И РАЗБЛОКИРОВКУ
        turnScreenOnAndUnlock()

        // Инициализируем AudioManager для управления громкостью
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        // Проверяем, запущено ли приложение из сервиса для срабатывания будильника
        if (intent?.getBooleanExtra("START_ALARM", false) == true) {
            val description = intent.getStringExtra("ALARM_DESCRIPTION") ?: "GPS будильник"
            isAutoTriggered = intent.getBooleanExtra("AUTO_TRIGGERED", false)
            val fromService = intent.getBooleanExtra("FROM_SERVICE", false)

            Log.d(TAG, "🔔 Alarm intent received - From service: $fromService, Auto: $isAutoTriggered")

            // НЕМЕДЛЕННО запускаем будильник
            safeStartAlarm(description)
        }

        // Настройка OpenStreetMap
        Configuration.getInstance().apply {
            load(this@MainActivity, getSharedPreferences("osmdroid", MODE_PRIVATE))
            userAgentValue = packageName
        }

        createLayout()

        if (hasLocationPermissions()) {
            initializeApp()
            startLocationTrackingService()
        } else {
            requestLocationPermissions()
        }
    }

    // ДОБАВЬТЕ ЭТОТ МЕТОД ДЛЯ ПРОБУЖДЕНИЯ УСТРОЙСТВА
    private fun turnScreenOnAndUnlock() {
        try {
            // Включаем экран
            window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                        android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                        android.view.WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )

            // Для новых версий Android
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                setTurnScreenOn(true)
                setShowWhenLocked(true)
            }

            Log.d(TAG, "📱 Screen turned on and unlocked")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error turning screen on: ${e.message}")
        }
    }

    private fun createLayout() {
        val mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.WHITE)
        }

        // Заголовок
        val titleText = TextView(this).apply {
            text = "🗺️ GPS Alarm"
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.BLACK)
            gravity = android.view.Gravity.CENTER
            setPadding(0, 15, 0, 15)
            setBackgroundColor(Color.parseColor("#E3F2FD"))
        }
        mainLayout.addView(titleText)

        // Статус
        statusText = TextView(this).apply {
            text = "📡 Загружаем карту..."
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(20, 10, 20, 10)
            gravity = android.view.Gravity.CENTER
            setBackgroundColor(Color.parseColor("#F5F5F5"))
        }
        mainLayout.addView(statusText)

        // Карта OpenStreetMap
        mapView = MapView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0
            ).apply {
                weight = 1f
            }
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(15.0)
            controller.setCenter(GeoPoint(55.7558, 37.6173))
        }
        mainLayout.addView(mapView)

        // Описание будильника
        alarmDescriptionText = TextView(this).apply {
            text = "Долгое нажатие на карту создает зону будильника"
            textSize = 12f
            setTextColor(Color.GRAY)
            setPadding(20, 10, 20, 10)
            gravity = android.view.Gravity.CENTER
        }
        mainLayout.addView(alarmDescriptionText)

        // Панель кнопок
        val buttonLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setPadding(10, 10, 10, 10)
            }
        }

        // Кнопка определения местоположения
        val locationButton = Button(this).apply {
            text = "📍 Мое местоположение"
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                weight = 1f
                marginEnd = 5
            }
            setOnClickListener {
                findMyLocation()
            }
        }
        buttonLayout.addView(locationButton)

        // Кнопка удаления зоны будильника
        removeAlarmZoneButton = Button(this).apply {
            text = "🗑️ Убрать зону будильника"
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                weight = 1f
                marginStart = 5
            }
            setOnClickListener {
                removeAlarmZone()
            }
        }
        buttonLayout.addView(removeAlarmZoneButton)

        mainLayout.addView(buttonLayout)

        // Кнопка остановки будильника
        stopAlarmButton = Button(this).apply {
            text = "🔕 ОСТАНОВИТЬ БУДИЛЬНИК"
            textSize = 16f
            setBackgroundColor(Color.RED)
            setTextColor(Color.WHITE)
            setPadding(0, 20, 0, 20)
            visibility = android.view.View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                safeStopAlarm()
            }
        }
        mainLayout.addView(stopAlarmButton)

        setContentView(mainLayout)
        setupMap()
    }

    private fun setupMap() {
        try {
            val provider = GpsMyLocationProvider(this)

            myLocationOverlay = MyLocationNewOverlay(provider, mapView).apply {
                // Используем наш вытянутый черный треугольник
                val blackIcon = createBlackLocationIcon()
                setPersonIcon(blackIcon)
                setDirectionIcon(blackIcon)

                enableMyLocation()
                enableFollowLocation()
                isDrawAccuracyEnabled = true
            }
            mapView.overlays.add(myLocationOverlay)

            val mapEventsReceiver = object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean = false
                override fun longPressHelper(p: GeoPoint?): Boolean {
                    p?.let { point ->
                        showAlarmSetupDialog(point)
                    }
                    return true
                }
            }

            val mapEventsOverlay = MapEventsOverlay(mapEventsReceiver)
            mapView.overlays.add(mapEventsOverlay)

            updateStatus("✅ Карта загружена! Долгое нажатие создает зону будильника")

        } catch (e: Exception) {
            Log.e(TAG, "Error setting up map: ${e.message}", e)
            updateStatus("❌ Ошибка загрузки карты")
        }
    }

    // МЕТОД ДЛЯ СОЗДАНИЯ ТРЕУГОЛЬНИКА КАК В НАВИГАТОРЕ
    private fun createBlackLocationIcon(): Bitmap {
        val width = 42   // Ширина
        val height = 66  // Высота
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Прозрачный фон
        canvas.drawColor(Color.TRANSPARENT)

        // Рисуем вытянутый черный треугольник с вырезом
        val paint = Paint().apply {
            color = Color.BLACK
            isAntiAlias = true
            style = Paint.Style.FILL
        }

        // Создаем основной треугольник с расширенными нижними углами
        val path = android.graphics.Path()
        path.moveTo(width / 2f, 0f)                          // Верхняя острая точка
        path.lineTo(width.toFloat() + 5, height.toFloat())   // Правый нижний угол (расширен)
        path.lineTo(-5f, height.toFloat())                   // Левый нижний угол (расширен)
        path.close()

        canvas.drawPath(path, paint)

        // Создаем треугольный вырез снизу
        val cutoutPaint = Paint().apply {
            color = Color.TRANSPARENT
            isAntiAlias = true
            style = Paint.Style.FILL
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
        }

        val cutoutPath = android.graphics.Path()
        val cutoutWidth = width * 0.6f  // Ширина выреза
        val cutoutDepth = height * 0.17f // Глубина выреза

        cutoutPath.moveTo(width / 2f - cutoutWidth / 2, height.toFloat()) // Левый край выреза
        cutoutPath.lineTo(width / 2f, height.toFloat() - cutoutDepth)     // Верх выреза
        cutoutPath.lineTo(width / 2f + cutoutWidth / 2, height.toFloat()) // Правый край выреза
        cutoutPath.close()

        canvas.drawPath(cutoutPath, cutoutPaint)

        // Белая обводка для контраста
        val strokePaint = Paint().apply {
            color = Color.WHITE
            isAntiAlias = true
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }

        // Обводим основной треугольник
        canvas.drawPath(path, strokePaint)

        return bitmap
    }

    private fun removeAlarmZone() {
        try {
            // Удаляем зону будильника с карты
            alarmCircle?.let { circle ->
                mapView.overlays.remove(circle)
                alarmCircle = null
                mapView.invalidate()
            }

            // Очищаем данные будильника
            alarmCenter = null
            clearAlarmData()

            // Обновляем интерфейс
            alarmDescriptionText.text = "Долгое нажатие на карту создает зону будильника"
            updateStatus("✅ Зона будильника удалена!")

            Toast.makeText(this, "🗑️ Зона будильника удалена", Toast.LENGTH_SHORT).show()

            // Останавливаем сервис отслеживания
            stopLocationTrackingService()

        } catch (e: Exception) {
            Log.e(TAG, "Error removing alarm zone: ${e.message}")
            updateStatus("❌ Ошибка удаления зоны")
        }
    }

    private fun stopLocationTrackingService() {
        try {
            val stopIntent = Intent(this, LocationTrackingService::class.java)
            stopIntent.action = "STOP_TRACKING"
            startService(stopIntent)
            Log.d(TAG, "🛑 Location tracking service stopped")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error stopping location service: ${e.message}")
        }
    }

    private fun findMyLocation() {
        if (!hasLocationPermissions()) {
            requestLocationPermissions()
            return
        }

        try {
            // Включаем отслеживание местоположения
            myLocationOverlay.enableMyLocation()
            myLocationOverlay.enableFollowLocation()

            // Получаем текущее местоположение
            val myLocation = myLocationOverlay.myLocation
            if (myLocation != null) {
                mapView.controller.animateTo(myLocation)
                updateStatus("📍 Найдено ваше местоположение!")
                Toast.makeText(this, "📍 Ваше местоположение найдено!", Toast.LENGTH_SHORT).show()
            } else {
                // Если местоположение еще не определено, используем LocationManager
                getCurrentLocation()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error finding location: ${e.message}")
            updateStatus("❌ Ошибка определения местоположения")
            getCurrentLocation()
        }
    }

    private fun getCurrentLocation() {
        try {
            locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }

            val locationListener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    val currentLocation = GeoPoint(location.latitude, location.longitude)
                    mapView.controller.animateTo(currentLocation)
                    updateStatus("📍 Найдено ваше местоположение!")
                    Toast.makeText(this@MainActivity, "📍 Ваше местоположение найдено!", Toast.LENGTH_SHORT).show()

                    // Убираем слушатель после первого определения
                    locationManager.removeUpdates(this)
                }

                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }

            // Запрашиваем обновление местоположения
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    1000,
                    1f,
                    locationListener
                )
            }

            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    1000,
                    1f,
                    locationListener
                )
            }

            // Также пробуем получить последнее известное местоположение
            var lastLocation: Location? = null
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lastLocation = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            }
            if (lastLocation == null && locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lastLocation = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            }

            lastLocation?.let { location ->
                val currentLocation = GeoPoint(location.latitude, location.longitude)
                mapView.controller.animateTo(currentLocation)
                updateStatus("📍 Используем последнее известное местоположение")
                Toast.makeText(this, "📍 Используем последнее известное местоположение", Toast.LENGTH_SHORT).show()
            }

        } catch (e: SecurityException) {
            Log.e(TAG, "Security exception: ${e.message}")
            updateStatus("❌ Нет разрешения на доступ к местоположению")
        } catch (e: Exception) {
            Log.e(TAG, "Error getting current location: ${e.message}")
            updateStatus("❌ Ошибка определения местоположения")
        }
    }

    private fun showAlarmSetupDialog(point: GeoPoint) {
        try {
            val dialog = AlertDialog.Builder(this)
            dialog.setTitle("Настройка GPS будильника")

            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(40, 20, 40, 20)
            }

            val radiusLabel = TextView(this).apply {
                text = "Радиус зоны (50-1000 метров):"
                textSize = 16f
                setTextColor(Color.BLACK)
                setPadding(0, 0, 0, 10)
            }
            container.addView(radiusLabel)

            val etRadius = EditText(this).apply {
                setText("100")
                hint = "Введите радиус от 50 до 1000"
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setPadding(20, 20, 20, 20)
                setBackgroundColor(Color.parseColor("#F0F0F0"))
                setTextColor(Color.BLACK)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = 20
                }
            }
            container.addView(etRadius)

            val descLabel = TextView(this).apply {
                text = "Описание будильника:"
                textSize = 16f
                setTextColor(Color.BLACK)
                setPadding(0, 0, 0, 10)
            }
            container.addView(descLabel)

            val etDescription = EditText(this).apply {
                setText("Моя остановка")
                hint = "Например: Моя остановка, Работа, Дом и т.д."
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                setPadding(20, 20, 20, 20)
                setBackgroundColor(Color.parseColor("#F0F0F0"))
                setTextColor(Color.BLACK)
                minHeight = 150
                gravity = android.view.Gravity.TOP
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = 30
                }
            }
            container.addView(etDescription)

            dialog.setView(container)

            dialog.setPositiveButton("Сохранить") { dialogInterface, which ->
                try {
                    val radiusText = etRadius.text.toString()
                    val descriptionText = etDescription.text.toString()

                    if (radiusText.isBlank()) {
                        Toast.makeText(this, "Введите радиус зоны", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }

                    val radius = radiusText.toDouble()
                    if (radius < 50 || radius > 1000) {
                        Toast.makeText(this, "Радиус должен быть от 50 до 1000 метров", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }

                    alarmRadius = radius
                    alarmDescription = if (descriptionText.isBlank()) "GPS будильник" else descriptionText

                    createAlarmZone(point, alarmRadius)

                } catch (e: NumberFormatException) {
                    Toast.makeText(this, "Введите корректный радиус", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Log.e(TAG, "Error saving alarm settings: ${e.message}")
                    Toast.makeText(this, "Ошибка сохранения", Toast.LENGTH_SHORT).show()
                }
            }

            dialog.setNegativeButton("Отмена") { dialogInterface, which ->
                dialogInterface.dismiss()
            }

            val alertDialog = dialog.create()
            alertDialog.show()

        } catch (e: Exception) {
            Log.e(TAG, "Error showing dialog: ${e.message}")
            Toast.makeText(this, "Ошибка открытия диалога", Toast.LENGTH_SHORT).show()
        }
    }

    private fun createAlarmZone(center: GeoPoint, radius: Double) {
        try {
            alarmCircle?.let { oldCircle ->
                mapView.overlays.remove(oldCircle)
            }

            alarmCenter = center
            alarmRadius = radius

            val circlePoints = ArrayList<GeoPoint>()
            for (i in 0..35) {
                val angle = Math.toRadians(i * 10.0)
                val latOffset = (radius / 111320) * cos(angle)
                val lonOffset = (radius / (111320 * cos(Math.toRadians(center.latitude)))) * sin(angle)

                circlePoints.add(GeoPoint(center.latitude + latOffset, center.longitude + lonOffset))
            }
            circlePoints.add(circlePoints[0])

            alarmCircle = Polygon().apply {
                points = circlePoints
                fillColor = Color.argb(70, 255, 0, 0)
                strokeColor = Color.RED
                strokeWidth = 4.0f
            }

            mapView.overlays.add(alarmCircle)
            mapView.controller.animateTo(center)
            mapView.invalidate()

            saveAlarmData(center, radius, alarmDescription)

            alarmDescriptionText.text = "✅ Будильник: $alarmDescription\n📏 Радиус: ${radius.toInt()}м"
            updateStatus("✅ Будильник '$alarmDescription' создан!")

            Toast.makeText(this, "🚨 Будильник '$alarmDescription' активирован!\nРадиус: ${radius.toInt()}м", Toast.LENGTH_LONG).show()

            // Перезапускаем сервис для немедленного отслеживания
            startLocationTrackingService()

        } catch (e: Exception) {
            Log.e(TAG, "Error creating alarm zone: ${e.message}")
            updateStatus("❌ Ошибка создания зоны")
        }
    }

    private fun saveAlarmData(center: GeoPoint, radius: Double, description: String) {
        val sharedPref = getSharedPreferences("gps_alarm", MODE_PRIVATE)
        with(sharedPref.edit()) {
            putFloat("alarm_latitude", center.latitude.toFloat())
            putFloat("alarm_longitude", center.longitude.toFloat())
            putFloat("alarm_radius", radius.toFloat())
            putString("alarm_description", description)
            putBoolean("alarm_active", true)
            apply()
        }
    }

    private fun clearAlarmData() {
        val sharedPref = getSharedPreferences("gps_alarm", MODE_PRIVATE)
        with(sharedPref.edit()) {
            putBoolean("alarm_active", false)
            apply()
        }
        Log.d(TAG, "🗑️ Alarm data cleared and deactivated")
    }

    private fun startLocationTrackingService() {
        try {
            LocationTrackingService.startService(this)
            Log.d(TAG, "📍 Location tracking service started (foreground)")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error starting location service: ${e.message}")
            // Пробуем стандартный способ если foreground не работает
            try {
                val serviceIntent = Intent(this, LocationTrackingService::class.java)
                startService(serviceIntent)
            } catch (e2: Exception) {
                Log.e(TAG, "❌ Error with standard service start: ${e2.message}")
            }
        }
    }

    private fun checkServiceRunning() {
        try {
            val manager = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val runningServices = manager.getRunningServices(Integer.MAX_VALUE)
            val isServiceRunning = runningServices.any {
                it.service.className == LocationTrackingService::class.java.name
            }

            if (isServiceRunning) {
                Log.d(TAG, "✅ Service is running")
                updateStatus("✅ Сервис отслеживания активен")
            } else {
                Log.d(TAG, "❌ Service is not running")
                updateStatus("❌ Сервис не запущен")
                // Перезапускаем сервис если он не работает
                startLocationTrackingService()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking service: ${e.message}")
        }
    }

    private fun safeStartAlarm(description: String = alarmDescription) {
        if (isAlarmActive) {
            Log.d(TAG, "⚠️ Alarm already active, skipping")
            return
        }

        try {
            isAlarmActive = true
            Log.d(TAG, "🚨 Starting alarm: $description")

            runOnUiThread {
                try {
                    stopAlarmButton.visibility = android.view.View.VISIBLE

                    if (isAutoTriggered) {
                        statusText.text = "🚨 ВЫ В ЗОНЕ БУДИЛЬНИКА!\n$description"
                        statusText.setBackgroundColor(Color.parseColor("#FF5252"))
                        statusText.setTextColor(Color.WHITE)
                    } else {
                        statusText.text = "🚨 $description"
                        statusText.setBackgroundColor(Color.parseColor("#FF9800"))
                        statusText.setTextColor(Color.WHITE)
                    }

                    // УСТАНАВЛИВАЕМ МАКСИМАЛЬНУЮ ГРОМКОСТЬ ПЕРЕД ЗАПУСКОМ БУДИЛЬНИКА
                    setMaxVolume()

                    // УСИЛЕННАЯ ВИБРАЦИЯ - ПРОБУЕМ РАЗНЫЕ СПОСОБЫ
                    try {
                        vibrator = getSystemService(Vibrator::class.java)

                        // Способ 1: Длинная вибрация
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                            val vibrationEffect = VibrationEffect.createOneShot(10000, VibrationEffect.DEFAULT_AMPLITUDE)
                            vibrator?.vibrate(vibrationEffect)
                        } else {
                            // Для старых версий
                            vibrator?.vibrate(10000)
                        }

                        // Способ 2: Паттерн вибрации
                        val vibrationPattern = longArrayOf(0, 1000, 500, 1000, 500, 1000, 500, 1000)
                        vibrator?.vibrate(vibrationPattern, 0)

                        Log.d(TAG, "📳 Vibration started")
                    } catch (e: Exception) {
                        Log.e(TAG, "❌ Error with vibration: ${e.message}")
                    }

                    // ГРОМКИЙ ЗВУК БУДИЛЬНИКА НА МАКСИМАЛЬНОЙ ГРОМКОСТИ
                    try {
                        mediaPlayer?.release()

                        // Пробуем разные URI для звука будильника
                        val alarmUri = android.provider.Settings.System.DEFAULT_ALARM_ALERT_URI

                        mediaPlayer = MediaPlayer.create(this, alarmUri).apply {
                            setOnErrorListener { mp, what, extra ->
                                Log.e(TAG, "❌ MediaPlayer error: $what, $extra")
                                // Пробуем альтернативный способ
                                tryAlternativeAlarmSound()
                                true
                            }
                            isLooping = true
                            setVolume(1.0f, 1.0f) // Максимальная громкость
                            start()
                        }

                        Log.d(TAG, "🔊 Alarm sound started at MAX volume")

                    } catch (e: Exception) {
                        Log.e(TAG, "❌ Error playing alarm sound: ${e.message}")
                        tryAlternativeAlarmSound()
                    }

                    // ЯРКОЕ УВЕДОМЛЕНИЕ
                    if (isAutoTriggered) {
                        Toast.makeText(this, "🚨 ВЫ В ЗОНЕ БУДИЛЬНИКА: $description", Toast.LENGTH_LONG).show()

                        // Дополнительное уведомление в статус-бар
                        createAlarmNotification(description)
                    }

                    Log.d(TAG, "🎉 Alarm fully activated at MAX volume!")

                } catch (e: Exception) {
                    Log.e(TAG, "❌ Error in UI during alarm: ${e.message}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error starting alarm: ${e.message}")
            isAlarmActive = false
        }
    }

    // МЕТОД ДЛЯ УСТАНОВКИ МАКСИМАЛЬНОЙ ГРОМКОСТИ
    private fun setMaxVolume() {
        try {
            // Устанавливаем максимальную громкость для медиа (звук будильника)
            val maxMediaVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, maxMediaVolume, 0)

            // Также устанавливаем максимальную громкость для будильника
            val maxAlarmVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, maxAlarmVolume, 0)

            // И для уведомлений на всякий случай
            val maxNotificationVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION)
            audioManager.setStreamVolume(AudioManager.STREAM_NOTIFICATION, maxNotificationVolume, 0)

            Log.d(TAG, "🔊 Volume set to MAX: Media=$maxMediaVolume, Alarm=$maxAlarmVolume, Notification=$maxNotificationVolume")

            // Отключаем беззвучный режим
            audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL

            Toast.makeText(this, "🔊 Громкость установлена на максимум!", Toast.LENGTH_SHORT).show()

        } catch (e: Exception) {
            Log.e(TAG, "❌ Error setting max volume: ${e.message}")
        }
    }

    // ДОБАВЬТЕ ЭТОТ МЕТОД ДЛЯ АЛЬТЕРНАТИВНОГО ЗВУКА
    private fun tryAlternativeAlarmSound() {
        try {
            Log.d(TAG, "🔄 Trying alternative alarm sound...")

            // Пробуем системный звук уведомления
            val alternativeUri = android.provider.Settings.System.DEFAULT_NOTIFICATION_URI
            mediaPlayer = MediaPlayer.create(this, alternativeUri).apply {
                isLooping = true
                setVolume(1.0f, 1.0f)
                start()
            }
            Log.d(TAG, "🔊 Alternative alarm sound started at MAX volume")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Alternative alarm sound also failed: ${e.message}")
        }
    }

    // ДОБАВЬТЕ МЕТОД ДЛЯ СОЗДАНИЯ УВЕДОМЛЕНИЯ
    private fun createAlarmNotification(description: String) {
        try {
            val channelId = "alarm_channel"

            // Создаем канал для уведомлений (для Android 8.0+)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    channelId,
                    "Будильник",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    setDescription("Уведомления о срабатывании будильника")
                    enableLights(true)
                    lightColor = Color.RED
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 1000, 500, 1000)
                }
                val notificationManager = getSystemService(NotificationManager::class.java)
                notificationManager.createNotificationChannel(channel)
            }

            val notification = NotificationCompat.Builder(this, channelId)
                .setContentTitle("🚨 GPS БУДИЛЬНИК!")
                .setContentText("Вы в зоне: $description")
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setAutoCancel(true)
                .build()

            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.notify(125, notification)

        } catch (e: Exception) {
            Log.e(TAG, "❌ Error creating notification: ${e.message}")
        }
    }

    private fun safeStopAlarm() {
        if (!isAlarmActive) return

        try {
            isAlarmActive = false
            isAutoTriggered = false
            clearAlarmData()

            // ОСТАНАВЛИВАЕМ БУДИЛЬНИК В СЕРВИСЕ
            stopAlarmInService()

            runOnUiThread {
                try {
                    stopAlarmButton.visibility = android.view.View.GONE
                    statusText.text = "✅ Будильник остановлен"
                    statusText.setBackgroundColor(Color.parseColor("#F5F5F5"))
                    statusText.setTextColor(Color.DKGRAY)

                    // Останавливаем локальные звук и вибрацию
                    try {
                        mediaPlayer?.stop()
                        mediaPlayer?.release()
                        mediaPlayer = null
                    } catch (e: Exception) {
                        Log.e(TAG, "Error stopping media player: ${e.message}")
                    }

                    try {
                        vibrator?.cancel()
                    } catch (e: Exception) {
                        Log.e(TAG, "Error stopping vibration: ${e.message}")
                    }

                    Toast.makeText(this, "Будильник выключен", Toast.LENGTH_SHORT).show()

                } catch (e: Exception) {
                    Log.e(TAG, "Error in UI during stop alarm: ${e.message}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping alarm: ${e.message}")
        }
    }

    // ДОБАВЬ ЭТОТ МЕТОД ДЛЯ ОСТАНОВКИ СЕРВИСА
    private fun stopAlarmInService() {
        try {
            // Способ 1: Через Intent с командой остановки
            val stopIntent = Intent(this, LocationTrackingService::class.java)
            stopIntent.action = "STOP_ALARM"
            startService(stopIntent)

            Log.d(TAG, "🛑 Stop command sent to service")
        } catch (e: Exception) {
            Log.e(TAG, "❌ Error stopping service alarm: ${e.message}")

            // Способ 2: Если не получается, перезапускаем сервис
            try {
                stopService(Intent(this, LocationTrackingService::class.java))
                // Через секунду запускаем заново без будильника
                Thread {
                    Thread.sleep(1000)
                    startLocationTrackingService()
                }.start()
            } catch (e2: Exception) {
                Log.e(TAG, "❌ Error with fallback stop: ${e2.message}")
            }
        }
    }

    private fun updateStatus(message: String) {
        runOnUiThread {
            try {
                statusText.text = message
                Log.d(TAG, "Status: $message")
            } catch (e: Exception) {
                Log.e(TAG, "Error updating status: ${e.message}")
            }
        }
    }

    private fun hasLocationPermissions(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestLocationPermissions() {
        val permissions = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        ActivityCompat.requestPermissions(this, permissions, LOCATION_PERMISSION_REQUEST)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == LOCATION_PERMISSION_REQUEST && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            initializeApp()
            startLocationTrackingService()
            updateStatus("✅ Разрешения получены!")
        } else {
            updateStatus("❌ Нужны разрешения для работы GPS будильника")
        }
    }

    private fun initializeApp() {
        updateStatus("🚀 Приложение готово к работе!")
    }

    override fun onResume() {
        super.onResume()
        try {
            mapView.onResume()
            // Включаем отслеживание местоположения при возобновлении
            if (hasLocationPermissions()) {
                myLocationOverlay.enableMyLocation()
            }
            // Проверяем работу сервиса
            checkServiceRunning()

            // ПРОВЕРЯЕМ НУЖНО ЛИ ОСТАНОВИТЬ БУДИЛЬНИК ПРИ ВОЗОБНОВЛЕНИИ
            checkAndStopAlarmIfNeeded()

        } catch (e: Exception) {
            Log.e(TAG, "Error in onResume: ${e.message}")
        }
    }

    // ДОБАВЬ ЭТОТ МЕТОД
    private fun checkAndStopAlarmIfNeeded() {
        val sharedPref = getSharedPreferences("gps_alarm", MODE_PRIVATE)
        val isAlarmActiveInPrefs = sharedPref.getBoolean("alarm_active", false)

        // Если будильник не активен в настройках, но у нас отображается как активный - останавливаем
        if (!isAlarmActiveInPrefs && isAlarmActive) {
            Log.d(TAG, "🛑 Alarm should be stopped based on preferences")
            safeStopAlarm()
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            mapView.onPause()
            // Отключаем отслеживание местоположения при паузе
            myLocationOverlay.disableMyLocation()
        } catch (e: Exception) {
            Log.e(TAG, "Error in onPause: ${e.message}")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            safeStopAlarm()
            mapView.overlays.clear()
        } catch (e: Exception) {
            Log.e(TAG, "Error in onDestroy: ${e.message}")
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)

        Log.d(TAG, "📱 onNewIntent called")

        if (intent?.getBooleanExtra("START_ALARM", false) == true) {
            val description = intent.getStringExtra("ALARM_DESCRIPTION") ?: "GPS будильник"
            isAutoTriggered = intent.getBooleanExtra("AUTO_TRIGGERED", false)
            val fromService = intent.getBooleanExtra("FROM_SERVICE", false)

            Log.d(TAG, "🔔 Alarm from onNewIntent - From service: $fromService")

            // НЕМЕДЛЕННО запускаем будильник
            safeStartAlarm(description)
        }
    }
}