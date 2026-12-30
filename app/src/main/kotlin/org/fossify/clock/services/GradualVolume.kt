package org.fossify.clock.services

import kotlin.math.pow

/** The time in which an alarm gets as much louder as by one step of the system volume. */
private const val STEP_MILLIS = 3_000f

/** What lies between the lowest and the highest alarm volume, as in Android's volume curve for the speaker. */
private const val VOLUME_RANGE_DECIBELS = 30f

private const val DECIBELS_PER_FACTOR_TEN = 20

/**
 * The part of the system's alarm volume, 0 to 1, at which a gradually louder alarm plays. It starts out about as loud
 * as it would be at volume 1 and arrives at the user's [volume] one step after the other.
 */
internal fun gradualGain(volume: Int, maxVolume: Int, elapsedMillis: Long): Float {
    val missingSteps = (volume - 1 - elapsedMillis / STEP_MILLIS).coerceAtLeast(0f)
    val decibels = -missingSteps * VOLUME_RANGE_DECIBELS / maxVolume
    return 10f.pow(decibels / DECIBELS_PER_FACTOR_TEN)
}
