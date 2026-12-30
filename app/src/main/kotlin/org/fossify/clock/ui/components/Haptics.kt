package org.fossify.clock.ui.components

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

// The vocabulary of touch feedback: one call for one action of the finger, never for something the app does by itself.
// Compose honours the system's touch feedback setting and picks an older effect where Android lacks one of these.

/** A switch, day or check box was flipped. */
internal fun HapticFeedback.toggle(on: Boolean) =
    performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)

/** Something started, was saved, snoozed or dismissed. */
internal fun HapticFeedback.confirm() = performHapticFeedback(HapticFeedbackType.Confirm)

/** The input was not accepted. */
internal fun HapticFeedback.reject() = performHapticFeedback(HapticFeedbackType.Reject)

/** A light action such as a lap, a pause or another tab. */
internal fun HapticFeedback.tap() = performHapticFeedback(HapticFeedbackType.ContextClick)

/** One of many steps was passed: a slot in a list, a number on a wheel or on the dial. */
internal fun HapticFeedback.step() = performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
