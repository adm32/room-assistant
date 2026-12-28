package com.example.ava.updates

import android.content.Context
import com.example.ava.BuildConfig
import com.example.ava.permissions.SystemSetting
import com.example.ava.settings.VoiceSatelliteSettingsStore
import com.example.ava.settings.builtInWakeWords
import com.example.ava.settings.downloadedWakeWords
import com.example.ava.settings.homeWakeWords
import com.example.ava.wakewords.microwakeword.MicroWakeWordModel
import com.example.ava.wakewords.models.WakeWord
import com.example.ava.wakewords.providers.withNewer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private val FIRST_CHECK_AFTER = 20.seconds
private val CHECK_EVERY = 12.hours
private val RETRY_WHEN_BUSY_AFTER = 60.seconds

// The other wake words come from other projects
private val UPDATED_WAKE_WORDS = listOf("gemini")

/** Keeps the wake words and the app up to date while it runs, if the user wants that. */
@Singleton
class Updates @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val satelliteSettingsStore: VoiceSatelliteSettingsStore,
    val app: AppUpdater
) {
    // Continues if the screen or the connection that started it goes away
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val wakeWords = WakeWordUpdater(
        downloaded = downloadedWakeWords(context),
        wakeWords = {
            builtInWakeWords(context).withNewer(downloadedWakeWords(context).get())
                .filter { it.id in UPDATED_WAKE_WORDS }
        },
        fetch = { name -> download("${BuildConfig.WAKE_WORD_URL}/$name") { it.readBytes() } },
        check = ::checkModel
    )

    /** The ones that Home Assistant has itself. */
    val fromHome: HomeWakeWords = HomeWakeWords(
        saved = homeWakeWords(context),
        fetch = { url -> download(url) { it.readBytes() } },
        check = ::checkModel
    )

    /** Emits when wake words were updated. */
    val wakeWordUpdates = combine(wakeWords.updates, fromHome.updates) { a, b -> a + b }

    /** Fails if the app can't use the model. */
    private fun checkModel(wakeWord: WakeWord, model: ByteArray) {
        MicroWakeWordModel(
            id = wakeWord.wake_word,
            model = ByteBuffer.allocateDirect(model.size).order(ByteOrder.nativeOrder())
                .apply { put(model); flip() },
            probabilityCutoff = wakeWord.micro.probability_cutoff,
            slidingWindowSize = wakeWord.micro.sliding_window_size
        ).close()
    }

    /** Checks for updates regularly, installs them while the app isn't [isBusy]. */
    suspend fun run(isBusy: suspend () -> Boolean) {
        delay(FIRST_CHECK_AFTER)
        while (true) {
            if (satelliteSettingsStore.autoUpdate.get()) {
                wakeWords.update()
                app.check()
                if (app.state.value.release != null && app.isAllowed && canRestart()) {
                    while (isBusy()) delay(RETRY_WHEN_BUSY_AFTER)
                    app.install(byUser = false)
                } else if (app.isAllowed && canRestart() && withContext(Dispatchers.IO) { app.isSlow() }) {
                    while (isBusy()) delay(RETRY_WHEN_BUSY_AFTER)
                    app.speedUp()
                }
            }
            delay(CHECK_EVERY)
        }
    }

    /** Checks for updates because the user asked for it. */
    fun checkNow() = scope.launch {
        wakeWords.update()
        app.check()
    }

    /** Installs the new version because the user asked for it. */
    fun installNow() = scope.launch { app.install(byUser = true) }

    /** An update stops the app. It has to be able to come back without anyone touching the phone. */
    private suspend fun canRestart() =
        satelliteSettingsStore.autoStart.get() && SystemSetting.canRestart(context)
}
