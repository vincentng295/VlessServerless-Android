package com.huskydg.serverless.net

import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Uses a freshly deployed Worker like an ordinary client for [DURATION_MS] before VLESS is
 * unlocked: small requests, uploads, downloads, a TCP check and a WebSocket echo.
 */
class WarmupRunner(domain: String, uuid: String) {

    companion object {
        const val DURATION_MS = 60_000L
        private const val MAX_FAILURES_IN_A_ROW = 3
    }

    class WarmupException(val test: String) : Exception(test)

    private val base = "https://$domain/test/$uuid"

    private val http = OkHttpClient.Builder()
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    private val tests: List<Pair<String, () -> Boolean>> = listOf(
        "ping" to ::ping,
        "echo" to ::echo,
        "download" to ::download,
        "tcp" to ::tcp,
        "websocket" to ::webSocket
    )

    /**
     * Runs for at least [DURATION_MS] and until every test has passed once.
     * Call on an IO dispatcher. Throws [WarmupException] after repeated failures.
     */
    suspend fun run(onProgress: (secondsLeft: Int) -> Unit) {
        val start = System.nanoTime()
        fun elapsedMs() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        val passed = mutableSetOf<String>()
        var failures = 0
        var index = 0
        while (elapsedMs() < DURATION_MS || passed.size < tests.size) {
            val (name, test) = tests[index % tests.size]
            val ok = runCatching { test() }.getOrDefault(false)
            if (ok) {
                passed += name
                failures = 0
                index++
            } else if (++failures >= MAX_FAILURES_IN_A_ROW) {
                throw WarmupException(name)
            }
            // Random pause between requests, shown as a once-per-second countdown.
            repeat(Random.nextInt(2, 5)) {
                onProgress(((DURATION_MS - elapsedMs()).coerceAtLeast(0) / 1000).toInt())
                delay(1_000)
            }
        }
    }

    private fun <T> call(path: String, body: ByteArray? = null, read: (Response) -> T): T {
        val request = Request.Builder().url("$base/$path")
        if (body != null) request.post(body.toRequestBody())
        return http.newCall(request.build()).execute().use(read)
    }

    private fun ping(): Boolean = call("ping") { it.isSuccessful }

    private fun echo(): Boolean {
        val data = Random.nextBytes(Random.nextInt(512, 8 * 1024))
        return call("echo", data) { it.isSuccessful && it.body?.bytes()?.contentEquals(data) == true }
    }

    private fun download(): Boolean {
        val size = Random.nextInt(16 * 1024, 128 * 1024)
        return call("download?bytes=$size") { it.isSuccessful && it.body?.bytes()?.size == size }
    }

    private fun tcp(): Boolean = call("tcp") { it.isSuccessful }

    private fun webSocket(): Boolean {
        val message = "hello-${Random.nextInt(1_000_000)}"
        val done = CountDownLatch(1)
        var reply: String? = null
        val socket = http.newWebSocket(
            Request.Builder().url("$base/ws").build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(message)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    reply = text
                    done.countDown()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    done.countDown()
                }
            }
        )
        done.await(10, TimeUnit.SECONDS)
        socket.close(1000, null)
        return reply == message
    }
}
