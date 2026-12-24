package com.example.ava.wakewords.microwakeword

// Has to be below every cutoff, see Sensitivity
private const val REARM_BELOW = 0.3f

/**
 * Decides from the probabilities of a model when its wake word was said. Each time counts once,
 * although the probability stays high for a while.
 */
internal class WakeWordTrigger(private val cutoff: Float, private val windowSize: Int) {
    private val probabilities = ArrayDeque<Float>(windowSize)
    private var isArmed = true
    private var highest = 0f

    /** The highest probability of the last time that something sounded like the wake word. */
    var lastScore = 0f
        private set

    /** Adds the next probability, returns whether the wake word was detected. */
    fun add(probability: Float): Boolean {
        if (probabilities.size == windowSize) probabilities.removeFirst()
        probabilities.add(probability)
        if (probabilities.size < windowSize) return false

        val average = probabilities.average().toFloat()
        if (average < REARM_BELOW) {
            isArmed = true
            if (highest > 0f) lastScore = highest
            highest = 0f
            return false
        }
        highest = maxOf(highest, average)
        if (!isArmed || average <= cutoff) return false
        isArmed = false
        return true
    }
}
