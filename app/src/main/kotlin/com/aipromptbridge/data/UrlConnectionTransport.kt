package com.aipromptbridge.data

import com.aipromptbridge.core.http.HttpRequest
import com.aipromptbridge.core.http.HttpResponse
import com.aipromptbridge.core.http.HttpStreamEvent
import com.aipromptbridge.core.http.HttpTransport
import com.aipromptbridge.core.http.NetworkException
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * HttpTransport on top of java.net.HttpURLConnection (no extra dependency).
 *
 * Cancellation: HttpURLConnection blocks and ignores thread interrupts, so each request runs on its own short-lived
 * thread and cancelling the coroutine calls connection.disconnect(), which unblocks that thread with an IOException.
 *
 * [stream] works the same way: a reader thread decodes the body as it arrives and hands it over through a bounded channel
 * (so a slow collector slows the reading down instead of piling text up). Cancelling the collector, or stopping early
 * (the provider saw its end marker), disconnects, which ends the reader thread.
 */
class UrlConnectionTransport : HttpTransport {

    override suspend fun execute(request: HttpRequest): HttpResponse =
        suspendCancellableCoroutine { continuation ->
            val connection = try {
                URL(request.url).openConnection() as HttpURLConnection
            } catch (e: IOException) {
                continuation.resumeWithException(NetworkException("Invalid URL: ${request.url}", e))
                return@suspendCancellableCoroutine
            } catch (e: ClassCastException) {
                continuation.resumeWithException(NetworkException("Only http(s) URLs are supported: ${request.url}", e))
                return@suspendCancellableCoroutine
            }

            continuation.invokeOnCancellation { connection.disconnect() }

            val worker = Thread {
                try {
                    val response = perform(connection, request)
                    if (continuation.isActive) continuation.resume(response)
                } catch (e: NetworkException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                } catch (e: RuntimeException) {
                    if (continuation.isActive) continuation.resumeWithException(NetworkException(e.message ?: "Unexpected error", e))
                }
            }
            worker.name = "aipb-http"
            worker.isDaemon = true
            worker.start()
        }

    override fun stream(request: HttpRequest): Flow<HttpStreamEvent> = callbackFlow {
        val connection = try {
            URL(request.url).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            close(NetworkException("Invalid URL: ${request.url}", e))
            return@callbackFlow
        } catch (e: ClassCastException) {
            close(NetworkException("Only http(s) URLs are supported: ${request.url}", e))
            return@callbackFlow
        }

        val worker = Thread {
            try {
                connection.requestMethod = request.method
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                // For a stream this bounds the silence between two reads, not the whole answer.
                connection.readTimeout = request.timeoutMs
                // A compressed stream can be held back by the compressor until its buffer fills: ask for plain bytes.
                if (request.headers.keys.none { it.equals("Accept-Encoding", ignoreCase = true) }) {
                    connection.setRequestProperty("Accept-Encoding", "identity")
                }
                for ((name, value) in request.headers) connection.setRequestProperty(name, value)

                val body = request.body
                if (body != null) {
                    connection.doOutput = true
                    connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }

                val status = connection.responseCode
                if (trySendBlocking(HttpStreamEvent.Head(status)).isFailure) return@Thread // collector is gone

                val source = if (status in 200..299) connection.inputStream else connection.errorStream
                if (source != null) {
                    // InputStreamReader decodes UTF-8 across read boundaries, so a multi-byte character is never cut.
                    InputStreamReader(source, Charsets.UTF_8).use { reader ->
                        val buffer = CharArray(STREAM_READ_CHARS)
                        while (true) {
                            val count = reader.read(buffer)
                            if (count < 0) break
                            if (trySendBlocking(HttpStreamEvent.Chunk(String(buffer, 0, count))).isFailure) return@Thread
                        }
                    }
                }
                close()
            } catch (e: IOException) {
                close(NetworkException(e.message ?: "I/O error", e)) // no-op if the collector already cancelled
            } catch (e: RuntimeException) {
                close(NetworkException(e.message ?: "Unexpected error", e))
            } finally {
                connection.disconnect()
            }
        }
        worker.name = "aipb-sse"
        worker.isDaemon = true
        worker.start()

        awaitClose { connection.disconnect() }
    }

    private fun perform(connection: HttpURLConnection, request: HttpRequest): HttpResponse {
        try {
            connection.requestMethod = request.method
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = request.timeoutMs
            for ((name, value) in request.headers) connection.setRequestProperty(name, value)

            val body = request.body
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return HttpResponse(status, text)
        } catch (e: IOException) {
            throw NetworkException(e.message ?: "I/O error", e)
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000

        /** Characters read at a time. A read returns as soon as ANY data is available, so this is a ceiling, not a delay. */
        const val STREAM_READ_CHARS = 2048
    }
}
