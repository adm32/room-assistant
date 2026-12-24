package com.example.ava.tv

/** Carrier frequency of Samsung remotes in Hz. */
const val SAMSUNG_CARRIER = 38_000

private const val ADDRESS = 0x07
private const val TICK = 560 // Microseconds, all durations are multiples of it
private const val GAP = 46_000 // Keeps two key presses apart

/** A key on a Samsung TV remote. */
enum class SamsungKey(val code: Int, val title: String, val icon: String) {
    POWER(0x02, "TV Power", "mdi:power"),
    POWER_ON(0x99, "TV Power On", "mdi:television"),
    POWER_OFF(0x98, "TV Power Off", "mdi:television-off"),
    VOLUME_UP(0x07, "TV Volume Up", "mdi:volume-plus"),
    VOLUME_DOWN(0x0B, "TV Volume Down", "mdi:volume-minus"),
    MUTE(0x0F, "TV Mute", "mdi:volume-mute"),
    SOURCE(0x01, "TV Source", "mdi:import"),
    CHANNEL_UP(0x12, "TV Channel Up", "mdi:chevron-up"),
    CHANNEL_DOWN(0x10, "TV Channel Down", "mdi:chevron-down");

    /**
     * One press of the key, as microseconds of light and darkness in turn. It has the address
     * twice, then the code and the inverted code, each byte with its lowest bit first.
     */
    fun toPattern(): IntArray {
        val pattern = mutableListOf(8 * TICK, 8 * TICK)
        for (byte in listOf(ADDRESS, ADDRESS, code, code.inv())) {
            for (bit in 0 until 8) {
                pattern += TICK
                pattern += if (byte shr bit and 1 == 1) 3 * TICK else TICK
            }
        }
        pattern += TICK
        pattern += GAP
        return pattern.toIntArray()
    }
}
