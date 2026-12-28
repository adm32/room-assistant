package com.example.ava.hub

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.scale
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

private const val COVER_SIZE = 256

/**
 * Android only tells an app which song plays on the phone if it may read the notifications. The user
 * can allow that for the island. This doesn't look at any of them.
 */
class SongListener : NotificationListenerService() {
    override fun onListenerConnected() {
        isConnected.value = true
    }

    override fun onListenerDisconnected() {
        isConnected.value = false
    }

    companion object {
        internal val isConnected = MutableStateFlow(false)
    }
}

class PhoneSong(val media: HubMedia, val cover: ImageBitmap?)

/** What plays on this phone, for example in Spotify. */
@Singleton
class PhoneMedia @Inject constructor(@ApplicationContext private val context: Context) {
    private val listener = ComponentName(context, SongListener::class.java)

    @Volatile
    private var controller: MediaController? = null

    val song: Flow<PhoneSong?> = SongListener.isConnected.flatMapLatest { if (it) songs() else flowOf(null) }

    fun isAllowed() = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

    fun openPermission() {
        val detail = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) null
        else Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener.flattenToString())
        listOfNotNull(detail, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)).firstOrNull { intent ->
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { Timber.w(it, "Can't open the notification access") }.isSuccess
        }
    }

    fun command(what: String) {
        val controls = controller?.transportControls ?: return
        when (what) {
            "play" -> controls.play()
            "pause" -> controls.pause()
            "next" -> controls.skipToNext()
            "previous" -> controls.skipToPrevious()
        }
    }

    private fun songs() = callbackFlow<PhoneSong?> {
        val sessions = context.getSystemService(MediaSessionManager::class.java)
        val handler = Handler(Looper.getMainLooper())
        fun tell() {
            trySend(controller?.song())
        }

        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = tell()
            override fun onMetadataChanged(metadata: MediaMetadata?) = tell()
        }

        // the first one is what the volume keys and headphones control
        fun follow(all: List<MediaController>?) {
            val new = all?.firstOrNull { it.packageName != context.packageName }
            if (new?.sessionToken != controller?.sessionToken) {
                controller?.unregisterCallback(callback)
                controller = new
                new?.registerCallback(callback, handler)
            }
            tell()
        }

        val changes = MediaSessionManager.OnActiveSessionsChangedListener { follow(it) }
        runCatching {
            sessions.addOnActiveSessionsChangedListener(changes, listener, handler)
            val now = sessions.getActiveSessions(listener)
            handler.post { follow(now) }
        }.onFailure {
            Timber.w(it, "Can't see what plays on this phone")
            trySend(null)
        }
        awaitClose {
            sessions.removeOnActiveSessionsChangedListener(changes)
            controller?.unregisterCallback(callback)
            controller = null
        }
    }

    private fun MediaController.song(): PhoneSong? {
        val about = metadata ?: return null
        val player = packageName
        fun text(vararg keys: String) = keys.firstNotNullOfOrNull { about.getString(it)?.takeIf(String::isNotBlank) }.orEmpty()
        val picture = about.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: about.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: about.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        return PhoneSong(
            HubMedia(
                title = text(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
                artist = text(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
                app = runCatching {
                    context.packageManager.run { getApplicationLabel(getApplicationInfo(player, 0)).toString() }
                }.getOrDefault(""),
                isPlaying = playbackState?.state.let { it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING }
            ), picture?.let(::small)
        )
    }

    /** As large as it is shown, and in the memory of this app. */
    private fun small(picture: Bitmap): ImageBitmap? = runCatching {
        val own = picture.copy(Bitmap.Config.ARGB_8888, false)
        own.scale(COVER_SIZE, COVER_SIZE * own.height / own.width.coerceAtLeast(1)).asImageBitmap()
    }.onFailure { Timber.w(it, "Can't read the cover") }.getOrNull()
}
