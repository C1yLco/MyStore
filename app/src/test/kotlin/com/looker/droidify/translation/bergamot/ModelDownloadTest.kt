package com.looker.droidify.translation.bergamot

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ModelDownloadTest {
    @TempDir
    lateinit var dir: File

    private val target get() = File(dir, "model")
    private val part get() = File(dir, "model.gz.part")
    private val url = "https://example.com/model.gz"
    private val updates = mutableListOf<Pair<Long, Long?>>()

    private fun record(bytes: Long, total: Long?) {
        updates += bytes to total
    }

    @Test
    fun `short response preserves bytes and validator for a new 206 request`() = runTest {
        val engine = MockEngine { request ->
            assertEquals("identity", request.headers[HttpHeaders.AcceptEncoding])
            if (request.headers[HttpHeaders.Range] == null) {
                respond(
                    "abc",
                    headers = headersOf(
                        HttpHeaders.ETag to listOf("\"v1\""),
                        HttpHeaders.ContentLength to listOf("6"),
                    ),
                )
            } else {
                assertEquals("bytes=3-", request.headers[HttpHeaders.Range])
                assertEquals("\"v1\"", request.headers["If-Range"])
                respond("def", HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, "bytes 3-5/6"))
            }
        }
        HttpClient(engine).use { client ->
            assertFailsWith<EOFException> { ModelDownload(client, target).download(url, ::record) }
            assertEquals("abc", part.readText())
            updates.clear()
            ModelDownload(client, target).download(url, ::record)
            assertEquals("abcdef", part.readText())
            assertEquals(3L to 6L, updates.first())
            assertEquals(6L to 6L, updates.last())
        }
    }

    @Test
    fun `200 ignoring range truncates and reports bytes without a total`() = runTest {
        part.writeText("obsolete")
        val engine = MockEngine { request ->
            assertEquals("bytes=8-", request.headers[HttpHeaders.Range])
            respond("new")
        }
        HttpClient(engine).use { ModelDownload(it, target).download(url, ::record) }
        assertEquals("new", part.readText())
        assertEquals(0L to null, updates.first())
        assertEquals(3L to null, updates.last())
    }

    @Test
    fun `416 with wrong length restarts without range`() = runTest {
        part.writeText("old")
        var calls = 0
        val engine = MockEngine { request ->
            if (++calls == 1) {
                assertEquals("bytes=3-", request.headers[HttpHeaders.Range])
                respond("", HttpStatusCode(416, "Range Not Satisfiable"), headersOf(HttpHeaders.ContentRange, "bytes */2"))
            } else {
                assertNull(request.headers[HttpHeaders.Range])
                respond("ok")
            }
        }
        HttpClient(engine).use { ModelDownload(it, target).download(url, ::record) }
        assertEquals("ok", part.readText())
        assertEquals(2, calls)
    }

    @Test
    fun `416 with complete gzip verifies before publishing`() = runTest {
        part.writeBytes(gzip())
        val size = part.length()
        val engine = MockEngine {
            respond("", HttpStatusCode(416, "Range Not Satisfiable"), headersOf(HttpHeaders.ContentRange, "bytes */$size"))
        }
        HttpClient(engine).use { ModelDownload(it, target).install(url, null, ::record) }
        assertEquals("model", target.readText())
        assertEquals(size to size, updates.single())
        assertFalse(part.exists())
    }

    @Test
    fun `checksum mismatch discards partial and never publishes`() = runTest {
        val engine = MockEngine { respond(gzip()) }
        HttpClient(engine).use { client ->
            assertFailsWith<ZipException> { ModelDownload(client, target).install(url, "bad", ::record) }
        }
        assertFalse(part.exists())
        assertFalse(target.exists())
        assertFalse(File(dir, "model.part").exists())
    }

    private fun gzip(): ByteArray = ByteArrayOutputStream().apply {
        GZIPOutputStream(this).use { it.write("model".toByteArray()) }
    }.toByteArray()
}
