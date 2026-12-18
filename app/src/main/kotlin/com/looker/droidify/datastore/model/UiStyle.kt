package com.looker.droidify.datastore.model

enum class UiStyle {
    DEFAULT, IOS, HYPER_OS, COLOR_OS, LIQUID_GLASS;

    companion object {
        fun fromPreference(value: String?): UiStyle =
            entries.firstOrNull { it.name == value } ?: DEFAULT
    }
}
