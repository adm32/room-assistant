package com.example.ava.wakewords.microwakeword

// Has to be below every cutoff, see Sensitivity
private const val REARM_BELOW = 0.3f

// Models give random results in their first second, until they have heard enough. There is one
// probability every 30 ms.
private const val WARM_UP = 33

/**
 * Decides from the probabilities of a model when its wake word was said. Each time counts once,
 * although the probability stays high for a while.
 */
internal class WakeWordTrigger(
    private val cutoff: Float,
    private val windowSize: Int,
    private var ignored: Int = WARM_UP
) {
    private val probabilities = ArrayDeque<Float>(windowSize)
    private var isArmed = true
    private var highest = 0f

    private var score: Float? = null

    /**
     * How much the last sound that was a bit like the wake word was like it, null if there was none
     * since the last call.
     */
    fun takeScore() = score.also { score = null }

    /** Adds the next probability, returns whether the wake word was detected. */
    fun add(probability: Float): Boolean {
        if (ignored > 0) {
            ignored--
            return false
        }
        if (probabilities.size == windowSize) probabilities.removeFirst()
        probabilities.add(probability)
        if (probabilities.size < windowSize) return false

        val average = probabilities.average().toFloat()
        if (average < REARM_BELOW) {
            isArmed = true
            if (highest > 0f) score = highest
            highest = 0f
            return false
        }
        highest = maxOf(highest, average)
        if (!isArmed || average <= cutoff) return false
        isArmed = false
        return true
    }
}
