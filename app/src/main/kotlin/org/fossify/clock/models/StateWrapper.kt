package org.fossify.clock.models

import com.google.gson.annotations.SerializedName

// Released builds were obfuscated and stored this field as "a".
data class StateWrapper(
    @SerializedName("a", alternate = ["state"]) val state: TimerState?,
)
