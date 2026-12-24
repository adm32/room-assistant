package com.example.ava.tv

import android.content.Context
import android.hardware.ConsumerIrManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/** The phone's infrared sender. */
class InfraredSender private constructor(private val manager: ConsumerIrManager) {
    private val mutex = Mutex()

    /** Presses a key once. Returns when it has been sent, so several presses don't overlap. */
    suspend fun press(key: SamsungKey) = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                manager.transmit(SAMSUNG_CARRIER, key.toPattern())
            } catch (e: RuntimeException) { // Phones throw different ones if the sender fails
                Timber.e(e, "Failed to send ${key.title}")
            }
        }
    }

    companion object {
        /** Returns null if the phone has no infrared sender. */
        fun find(context: Context): InfraredSender? =
            context.getSystemService(ConsumerIrManager::class.java)
                ?.takeIf { it.hasIrEmitter() }
                ?.let { InfraredSender(it) }
    }
}
