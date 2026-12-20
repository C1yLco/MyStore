package com.looker.droidify.work

import androidx.work.ExistingWorkPolicy
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal enum class AutoUpdateAction {
    CANCEL, KEEP, ENQUEUE;

    companion object {
        fun from(initial: Boolean, enabled: Boolean): AutoUpdateAction = when {
            !enabled -> CANCEL
            initial -> KEEP // Process startup is not an explicit opt-in.
            else -> ENQUEUE
        }
    }
}

internal enum class BatchOrigin(val policy: ExistingWorkPolicy) {
    MANUAL(ExistingWorkPolicy.REPLACE),
    LEGACY(ExistingWorkPolicy.KEEP),
    AUTOMATIC(ExistingWorkPolicy.KEEP);

    fun allowed(autoUpdate: Boolean): Boolean = this == MANUAL || autoUpdate
}

/** The WorkRequest UUID is the reference; a stopped worker can reopen its own snapshot. */
@Serializable
internal data class UpdateBatch(val packages: List<String>, val externalKeys: List<String>, val followUpdates: Boolean = false) {
    fun save(file: File) {
        file.writeText(Json.encodeToString(this))
    }

    companion object {
        fun read(file: File): UpdateBatch = Json.decodeFromString(file.readText())
    }
}
