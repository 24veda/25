package com.grammesh.app.core.ble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.grammesh.app.MainActivity
import com.grammesh.app.MeshApp
import com.grammesh.app.core.common.PrefKeys
import kotlinx.coroutines.*

/**
 * User-visible foreground service (type connectedDevice) that keeps the BLE engine alive while the user has the
 * mesh switched on. Android may still restrict or kill it (battery saver, OEM task killers) - see docs/LIMITATIONS.md.
 */
class MeshService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var notifyId = 100

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as MeshApp
        createChannels()
        try {
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
            ServiceCompat.startForeground(this, 1, ongoing(), type)
        } catch (e: Exception) { // e.g. missing Bluetooth permission on Android 14
            stopSelf(); return START_NOT_STICKY
        }
        app.ble.start()
        scope.launch {
            app.repo.events.collect { ev ->
                if (app.repo.pref(PrefKeys.NOTIFY, "1") != "1" || !BlePerms.notificationsGranted(this@MeshService)) return@collect
                val text = when (ev) { "message" -> "New message received"; "pairing" -> "Pairing activity - open GRAM-MESH"; "group" -> "Group invitation received"; else -> return@collect }
                val n = NotificationCompat.Builder(this@MeshService, "alerts").setSmallIcon(android.R.drawable.stat_notify_chat)
                    .setContentTitle("GRAM-MESH").setContentText(text).setAutoCancel(true).setContentIntent(openApp()).build()
                getSystemService(NotificationManager::class.java).notify(notifyId++, n)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        (application as MeshApp).ble.stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun openApp() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun ongoing(): Notification =
        NotificationCompat.Builder(this, "mesh")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("GRAM-MESH is running")
            .setContentText("Looking for nearby GRAM-MESH phones. Delivery is not guaranteed.")
            .setOngoing(true).setContentIntent(openApp()).build()

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("mesh", "Mesh running", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("alerts", "Messages and requests", NotificationManager.IMPORTANCE_DEFAULT))
    }
}
