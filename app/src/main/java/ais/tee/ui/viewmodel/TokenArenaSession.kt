package ais.tee.ui.viewmodel

import ais.tee.data.model.AiProvider
import ais.tee.data.preferences.LoadedProjectLibraryAsset
import ais.tee.data.tokenizer.TokenArenaTokenMeasurement
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** In-memory draft and measurements. Requests stay scoped to the visible panel. */
internal class TokenArenaSession {
    var prompt by mutableStateOf("")
        private set
    var attachment by mutableStateOf<LoadedProjectLibraryAsset?>(null)
        private set
    var provider by mutableStateOf(AiProvider.GEMINI)
        private set
    var model by mutableStateOf(provider.defaultModel)
    var measurements by mutableStateOf<List<TokenArenaTokenMeasurement>>(emptyList())
        private set

    val input: String
        get() = listOfNotNull(prompt.takeIf(String::isNotEmpty), attachment?.text).joinToString("\n\n")

    fun updatePrompt(value: String) {
        if (prompt == value) return
        prompt = value
        measurements = emptyList()
    }

    fun attach(value: LoadedProjectLibraryAsset?) {
        if (attachment == value) return
        attachment = value
        measurements = emptyList()
    }

    fun selectProvider(value: AiProvider) {
        if (provider == value) return
        provider = value
        model = value.defaultModel
    }

    fun record(countedInput: String, measurement: TokenArenaTokenMeasurement) {
        if (countedInput != input) return
        measurements = measurements.filterNot {
            it.providerId == measurement.providerId && it.modelName == measurement.modelName
        } + measurement
    }
}
