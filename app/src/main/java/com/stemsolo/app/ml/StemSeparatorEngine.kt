package com.stemsolo.app.ml

import com.stemsolo.app.audio.DecodedAudio
import com.stemsolo.app.audio.SeparatedStems

interface StemSeparatorEngine {
    val name: String
    val isNeuralModel: Boolean

    suspend fun separate(
        audio: DecodedAudio,
        onProgress: (Float) -> Unit = {}
    ): SeparatedStems
}
