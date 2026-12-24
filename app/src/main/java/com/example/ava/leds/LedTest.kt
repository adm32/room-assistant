package com.example.ava.leds

import kotlinx.coroutines.delay
import timber.log.Timber
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

private const val ATTEMPTS = 2
private val PAUSE = 1.seconds

internal val TEST_STATES = listOf(
    LedState(on = true, red = 1f, green = 0f, blue = 0f),
    LedState(on = true, red = 0f, green = 1f, blue = 0f),
    LedState(on = true, red = 0f, green = 0f, blue = 1f),
    LedState(on = true),
    LedState(on = false)
)

/**
 * Finds the commands an LED strip understands. The strip doesn't tell, so someone has to look
 * whether it shows the colours: call [showColors], and [next] until they do.
 */
class LedTest(model: LedModel, private val createLink: (LedModel) -> LedLink) {
    private val models = listOf(model) + model.alternatives()
    private var index = 0

    val model get() = models[index]
    val number get() = index + 1
    val count get() = models.size

    /** Continues with other commands, false if there are none left. */
    fun next(): Boolean {
        if (index == models.lastIndex) return false
        index++
        return true
    }

    /**
     * Shows red, green, blue and white, then turns the strip off. Skips commands the strip can't
     * receive, false if there are none left. Throws an IOException if the strip can't be reached.
     */
    suspend fun showColors(): Boolean {
        do {
            try {
                showModelColors()
                return true
            } catch (e: UnsupportedModelException) {
                Timber.d(e)
            }
        } while (next())
        return false
    }

    private suspend fun showModelColors() {
        repeat(ATTEMPTS) { attempt ->
            val link = createLink(model)
            try {
                TEST_STATES.forEach {
                    link.send(model.commands(it))
                    delay(PAUSE)
                }
                return
            } catch (e: IOException) {
                if (e is UnsupportedModelException || attempt == ATTEMPTS - 1) throw e
                Timber.w(e, "Failed to test LED strip")
            } finally {
                link.close()
            }
            delay(PAUSE)
        }
    }
}
