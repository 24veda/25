package com.grammesh.app.core.ble

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat

/** Version-aware permission helper. Only the permissions the running Android version needs are requested. */
object BlePerms {
    /** Android 12+: Nearby-devices permissions. Android 11 and older: location (an OS requirement for BLE scan results). */
    fun required(): List<String> =
        if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
        else listOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun notificationPermission(): String? = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null

    fun granted(ctx: Context): Boolean = required().all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

    fun notificationsGranted(ctx: Context): Boolean =
        notificationPermission()?.let { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED } ?: true

    /** Android 11 and older also need the system Location switch ON for BLE scanning. We never change it silently. */
    fun locationOk(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 31) return true
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return LocationManagerCompat.isLocationEnabled(lm)
    }

    fun explain(p: String): String = when (p) {
        Manifest.permission.BLUETOOTH_SCAN -> "Nearby devices (scan): find other GRAM-MESH phones. GRAM-MESH never uses it to find your location."
        Manifest.permission.BLUETOOTH_CONNECT -> "Nearby devices (connect): exchange messages with phones you approved."
        Manifest.permission.BLUETOOTH_ADVERTISE -> "Nearby devices (advertise): let other GRAM-MESH phones see you, if discoverability is on."
        Manifest.permission.ACCESS_FINE_LOCATION -> "Location: Android 11 and older only allows Bluetooth scanning with this permission. GRAM-MESH does not read or store your location."
        else -> p
    }
}
