package com.looker.droidify.translation.bergamot

import com.looker.droidify.data.encryption.sha256Hex
import com.looker.droidify.network.asNetworkError
import com.looker.droidify.network.diagnosticLabel
import com.looker.droidify.network.isTransientFailure
import com.looker.droidify.network.retryWhileTransient
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.ZipException

/** Offsets and progress always refer to the compressed object, never the unpacked model. */
internal class ModelDownload(private val client: HttpClient, private val target: File) {
    private val part = File("$target.gz.part")
    private val validator = File("$part.validator")

    suspend fun install(url: String, hash: String?, progress: (Long, Long?) -> Unit) {
        val failure = retryWhileTransient<Exception?>(
            label = "translation model",
            isTransient = { it?.asNetworkError()?.isTransientFailure() == true },
            describe = { checkNotNull(it).asNetworkError().diagnosticLabel() },
        ) {
            try {
                download(url, progress)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
        }
        if (failure != null) throw failure

        val unpacked = File("$target.part")
        try {
            part.inputStream().buffered().use { packed ->
                GZIPInputStream(packed).use { input ->
                    unpacked.outputStream().use { input.copyTo(it) }
                }
            }
            if (hash != null && !unpacked.sha256Hex().equals(hash, ignoreCase = true)) {
                throw ZipException("Model checksum mismatch")
            }
            check(unpacked.renameTo(target)) { "Cannot install model file" }
            discard()
        } catch (e: IOException) {
            if (e is ZipException || e is EOFException) discard()
            throw e
        } finally {
            unpacked.delete()
        }
    }

    private fun discard() {
        check(!part.exists() || part.delete())
        validator.delete()
    }

    internal suspend fun download(url: String, progress: (Long, Long?) -> Unit) {
        // Allow one clean restart for an unsatisfiable or inconsistent range.
        repeat(2) {
            val offset = part.length()
            val previous = validator.takeIf { it.isFile && offset > 0 }?.readText()
            val complete = client.prepareGet(url) {
                header(HttpHeaders.AcceptEncoding, "identity")
                if (offset > 0) {
                    header(HttpHeaders.Range, "bytes=$offset-")
                    previous?.let { header("If-Range", it) }
                }
            }.execute { response ->
                val headers = response.headers
                val range = headers[HttpHeaders.ContentRange]
                val tag = headers[HttpHeaders.ETag]?.takeUnless { it.startsWith("W/") }
                    ?: headers[HttpHeaders.LastModified]
                val length = headers[HttpHeaders.ContentLength]?.toLongOrNull()
                val changed = previous != null && tag != null && previous != tag
                val start: Long
                val total: Long?
                when (response.status.value) {
                    200 -> {
                        start = 0
                        total = length
                    }
                    206 -> {
                        val match = RANGE.matchEntire(range.orEmpty()) ?: return@execute false
                        start = match.groupValues[1].toLong()
                        total = match.groupValues[3].toLong()
                        if (start != offset || start >= total || match.groupValues[2].toLong() != total - 1 ||
                            (length != null && length != total - start) ||
                            changed
                        ) return@execute false
                    }
                    416 -> {
                        if (!changed && offset > 0 && range == "bytes */$offset") {
                            progress(offset, offset)
                            return@execute true // Still subject to gzip and checksum verification.
                        }
                        return@execute false
                    }
                    else -> error("Model request failed (${response.status.value})")
                }
                check(headers[HttpHeaders.ContentEncoding]?.equals("identity", true) != false)
                if (start == 0L) discard()
                if (tag != null && (start == 0L || tag != previous)) validator.writeText(tag)
                val channel = response.bodyAsChannel()
                val buffer = ByteArray(32 * 1024)
                var received = start
                progress(received, total)
                var last = System.nanoTime()
                FileOutputStream(part, start > 0).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = channel.readAvailable(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        received += count
                        val now = System.nanoTime()
                        if (now - last >= 150_000_000L) {
                            progress(received, total)
                            last = now
                        }
                    }
                }
                if (total != null && received < total) throw EOFException("Incomplete model download")
                if (total != null && received > total) return@execute false
                progress(received, total)
                true
            }
            if (complete) return
            discard()
        }
        error("Invalid model range response")
    }
}

private val RANGE = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")
