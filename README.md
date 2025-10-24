# GPS Alarm - Android приложение

## Описание
GPS Alarm - это Android приложение для создания геозонных будильников. Приложение позволяет установить будильник, который сработает когда пользователь войдет в заданную географическую зону.

## Основные функции
- Создание круговых геозон на карте
- Настройка радиуса (50-1000 метров)
- Установка описания для будильника
- Автоматическое срабатывание при входе в зону
- Громкий звуковой сигнал и вибрация
- Фоновое отслеживание местоположения

## Технологический стек
- Kotlin
- OpenStreetMap (osmdroid)
- Android Location Services
- MediaPlayer для звуковых сигналов
- Foreground Service для фоновой работы

## Ключевые классы

### MainActivity
- Основная активность приложения
- Работа с картой и интерфейсом
- Управление будильниками

### LocationTrackingService 
- Фоновый сервис отслеживания местоположения
- Проверка вхождения в геозоны
- Запуск будильников

## Установка и настройка

### Требования
- Android 6.0+ (API 23+)
- Разрешения на доступ к местоположению
- Интернет для загрузки карт

### Разрешения
```xml
<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
<uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.WAKE_LOCK" />
<uses-permission android:name="android.permission.VIBRATE" />
