package lv.macibu.telemetry.recording

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.Build

/** What this particular head unit actually has. Head units vary a lot: never assume a sensor exists. */
data class DeviceCapabilities(
    val manufacturer: String,
    val model: String,
    val sdkInt: Int,
    val release: String,
    val accelerometer: String?,
    val gyroscope: String?,
    val accelMaxHz: Int?,
    val gyroMaxHz: Int?,
    val gpsProvider: Boolean,
    val bluetooth: Boolean,
) {
    val hasAccelerometer get() = accelerometer != null
    val hasGyroscope get() = gyroscope != null
    val mode: String
        get() = when {
            !gpsProvider -> "Нет GPS — запись невозможна без OBD2-скорости"
            hasAccelerometer && hasGyroscope -> "GPS + акселерометр + гироскоп"
            hasAccelerometer -> "GPS + акселерометр (без гироскопа: повороты по GPS-курсу)"
            else -> "Только GPS (ускорения по изменению скорости)"
        }

    companion object {
        fun detect(context: Context): DeviceCapabilities {
            val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val gyr = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val bt = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) &&
                (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter != null
            fun hz(s: Sensor?) = s?.minDelay?.takeIf { it > 0 }?.let { 1_000_000 / it }
            return DeviceCapabilities(
                Build.MANUFACTURER, Build.MODEL, Build.VERSION.SDK_INT, Build.VERSION.RELEASE,
                acc?.let { "${it.name} (${it.vendor})" }, gyr?.let { "${it.name} (${it.vendor})" }, hz(acc), hz(gyr),
                LocationManager.GPS_PROVIDER in lm.allProviders, bt,
            )
        }
    }
}
