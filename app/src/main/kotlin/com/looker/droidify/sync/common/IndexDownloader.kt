package com.looker.droidify.sync.common

import android.content.Context
import com.looker.droidify.data.model.Repo
import com.looker.droidify.network.Downloader
import com.looker.droidify.network.NetworkResponse
import com.looker.droidify.network.ProgressListener
import com.looker.droidify.network.diagnosticLabel
import com.looker.droidify.utility.common.cache.Cache
import com.looker.droidify.utility.diagnostics.DiagnosticLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

suspend fun Downloader.downloadIndex(
    context: Context,
    repo: Repo,
    fileName: String,
    url: String,
    clean: Boolean = false,
    onProgress: ProgressListener? = null,
): File = withContext(Dispatchers.IO) {
    val indexFile = Cache.getIndexFile(context, "repo_${repo.id}_$fileName")
    // Only a partial full index can be resumed. Entry jars and diffs must start empty.
    DiagnosticLog.log(
        "download ${indexFile.name}: ${indexFile.length()} bytes already there, clean=$clean",
    )
    if (clean) indexFile.delete()
    val response = downloadToFile(
        url = url,
        target = indexFile,
        block = onProgress,
        headers = {
            if (repo.shouldAuthenticate) {
                with(requireNotNull(repo.authentication)) {
                    authentication(
                        username = username,
                        password = password,
                    )
                }
            }
            // The signed index timestamp isn't an HTTP Last-Modified value. A 304 would
            // leave us without the body we need, even for an unchanged entry.jar.
            "Cache-Control" headsWith "no-cache"
        },
    )
    DiagnosticLog.log(
        "download ${indexFile.name}: ${response.diagnosticLabel()}, now ${indexFile.length()} bytes, " +
            "${Cache.getEmptySpace(context) / 1_000_000} MB free",
    )
    // A download cut short leaves part of the file behind, which then fails to parse as an index, or
    // worse, as a diff merged into the full index: the sync has to stop on the download's own error.
    if (response is NetworkResponse.Error) {
        val cause = (response as? NetworkResponse.Error.IO)?.exception
        throw IOException("Index download failed: ${response.diagnosticLabel()}", cause)
    }
    indexFile
}

const val INDEX_V1_NAME = "index-v1.jar"
const val ENTRY_V2_NAME = "entry.jar"
const val INDEX_V2_NAME = "index-v2.json"
