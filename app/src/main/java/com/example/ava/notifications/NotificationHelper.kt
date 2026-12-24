package com.example.ava.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import com.example.ava.MainActivity
import com.example.ava.R
import com.example.ava.services.EXTRA_START_SATELLITE

private const val VOICE_SATELLITE_SERVICE_CHANNEL_ID = "VoiceSatelliteService"

fun createVoiceSatelliteServiceNotificationChannel(context: Context) {
    val channelName = "Voice Satellite Background Service"
    val chan = NotificationChannel(
        VOICE_SATELLITE_SERVICE_CHANNEL_ID,
        channelName,
        NotificationManager.IMPORTANCE_NONE
    )
    chan.lightColor = Color.BLUE
    chan.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    manager.createNotificationChannel(chan)
}

fun createVoiceSatelliteServiceNotification(context: Context, content: String): Notification {
    val notificationBuilder =
        NotificationCompat.Builder(context, VOICE_SATELLITE_SERVICE_CHANNEL_ID)

    // Open the app when the notification is clicked
    val pendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        },
        PendingIntent.FLAG_IMMUTABLE
    )
    val notification = notificationBuilder.setOngoing(true)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(content)
        .setPriority(NotificationManager.IMPORTANCE_LOW)
        .setCategory(Notification.CATEGORY_SERVICE)
        .setContentIntent(pendingIntent)
        .build()
    return notification
}

private const val ATTENTION_CHANNEL_ID = "Attention"
private const val NOT_LISTENING_ID = 10
private const val UPDATE_ID = 11

/** Tells the user that the satellite couldn't start by itself. */
fun showNotListeningNotification(context: Context) = showAttentionNotification(
    context, NOT_LISTENING_ID, R.string.notification_not_listening, R.string.notification_not_listening_text,
    Intent(context, MainActivity::class.java).putExtra(EXTRA_START_SATELLITE, true)
)

fun cancelNotListeningNotification(context: Context) =
    context.getSystemService(NotificationManager::class.java).cancel(NOT_LISTENING_ID)

/** Asks the user to confirm an update, for phones that don't install it without. */
fun showUpdateNotification(context: Context, confirm: Intent) = showAttentionNotification(
    context, UPDATE_ID, R.string.notification_update, R.string.notification_update_text, confirm
)

private fun showAttentionNotification(
    context: Context, id: Int, @StringRes title: Int, @StringRes text: Int, onClick: Intent
) {
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
        NotificationChannel(
            ATTENTION_CHANNEL_ID,
            context.getString(R.string.notification_channel_attention),
            NotificationManager.IMPORTANCE_DEFAULT
        )
    )
    manager.notify(
        id,
        NotificationCompat.Builder(context, ATTENTION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(context.getString(title))
            .setContentText(context.getString(text))
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, id, onClick.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .build()
    )
}
