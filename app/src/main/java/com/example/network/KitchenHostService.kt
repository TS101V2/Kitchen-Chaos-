package com.example.network

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R

/**
 * Android Foreground Service managing the host-authoritative server lifecycle.
 * Prevents OS process hibernation, ensures active WebRTC peer sockets remain open,
 * and displays an ongoing notification for transparency per Google Play policies.
 */
class KitchenHostService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val roomCode = intent?.getStringExtra(EXTRA_ROOM_CODE) ?: "------"
        val chefsCount = intent?.getIntExtra(EXTRA_CHEFS_COUNT, 1) ?: 1
        val endpointLabel = intent?.getStringExtra(EXTRA_ENDPOINT_LABEL)?.takeIf { it.isNotBlank() }

        createNotificationChannel()
        val notification = buildNotification(roomCode, chefsCount, endpointLabel)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Kitchen Chaos Multiplayer Host",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps direct player-hosted multiplayer sessions active."
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(roomCode: String, chefsCount: Int, endpointLabel: String?): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        )

        val stopIntent = Intent(this, KitchenHostService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        )

        val transportNote = endpointLabel ?: "LAN / Direct / Relay"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Kitchen Chaos Host ($roomCode)")
            .setContentText("Hosting • $chefsCount chef${if (chefsCount > 1) "s" else ""} • $transportNote")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .addAction(0, "Leave Session", stopPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "kitchen_chaos_host_channel"
        private const val NOTIFICATION_ID = 4041
        private const val EXTRA_ROOM_CODE = "extra_room_code"
        private const val EXTRA_CHEFS_COUNT = "extra_chefs_count"
        private const val EXTRA_ENDPOINT_LABEL = "extra_endpoint_label"
        private const val ACTION_STOP = "com.example.network.ACTION_STOP_HOST"

        fun start(context: Context, roomCode: String, chefsCount: Int = 1, endpointLabel: String? = null) {
            val intent = Intent(context, KitchenHostService::class.java).apply {
                putExtra(EXTRA_ROOM_CODE, roomCode)
                putExtra(EXTRA_CHEFS_COUNT, chefsCount)
                if (!endpointLabel.isNullOrBlank()) {
                    putExtra(EXTRA_ENDPOINT_LABEL, endpointLabel)
                }
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                // If app is not in foreground, gracefully catch
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, KitchenHostService::class.java)
            try {
                context.stopService(intent)
            } catch (e: Exception) {
            }
        }
    }
}
