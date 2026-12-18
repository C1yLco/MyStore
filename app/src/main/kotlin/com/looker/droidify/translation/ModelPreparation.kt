package com.looker.droidify.translation

sealed interface ModelPreparation {
    data object Preparing : ModelPreparation
    data class Downloading(
        val file: Int,
        val count: Int,
        val bytes: Long,
        val total: Long?,
    ) : ModelPreparation

    data object Ready : ModelPreparation
    data class Failed(val source: String, val target: String) : ModelPreparation
}
