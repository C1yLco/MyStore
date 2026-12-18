package com.looker.droidify.datastore.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

/** Stored by name in preferences and JSON backups. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
enum class TranslationEngine {
    /** Translation disabled. No engine selected; the Translate button is hidden. Default. */
    NONE,

    /** Mozilla offline translation after a one-time model download. */
    @JsonNames("MLKIT")
    BERGAMOT,

    /** A user-provided LibreTranslate instance (open source, self-hostable). Online. */
    LIBRETRANSLATE,

    /** Google's free, unofficial translate endpoint. Online, no setup, but not open source. */
    GOOGLE;

    companion object {
        fun fromPreference(name: String?): TranslationEngine =
            if (name == "MLKIT") BERGAMOT else entries.firstOrNull { it.name == name } ?: NONE
    }
}
