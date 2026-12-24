/**
 * Copyright (c) 2021 - 2026 Buijs Software
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */
package dev.buijs.rialto.core.utilities

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException
import java.util.concurrent.Flow
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * The limits of one fetch, which protect a build against a server that stalls or never stops sending.
 *
 * @property time the longest time the whole fetch may take, including the body
 * @property maxBytes the largest size of the body
 */
internal data class FetchLimits(
    val time: Duration = Duration.ofMinutes(2),
    val maxBytes: Long = 64L * 1024 * 1024,
)

/**
 * Fetches [url] over HTTP and returns its body.
 *
 * Redirects are followed, but never from `https` to `http` (K4.4). This function is the default of
 * [RemoteAccess.fetch][dev.buijs.rialto.core.sources.api.RemoteAccess.fetch].
 *
 * @throws IOException when the fetch fails or exceeds [limits]
 * @throws IllegalStateException when the status is not 200
 * @throws InterruptedException when the thread is interrupted while it waits
 */
internal fun httpFetch(
    url: URI,
    limits: FetchLimits = FetchLimits(),
): ByteArray {
    val request =
        HttpRequest
            .newBuilder(url)
            .timeout(limits.time)
            .GET()
            .build()

    // NORMAL follows redirects, but never from https to http (K4.4).
    val client =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()

    val response =
        client.sendAsync(request) { answer ->
            // Refused before the body is read, as the page of an error can be large as well.
            check(answer.statusCode() == 200) { "HTTP ${answer.statusCode()}" }

            Limited(limits.maxBytes)
        }

    val answer =
        try {
            response.await(limits.time)
        } finally {
            // Stops a fetch that is still running, rather than waiting for it as close would.
            response.cancel(true)
            client.shutdownNow()
        }

    return answer.body()
}

/**
 * Returns the result of this future, and waits for it at most [time].
 *
 * @throws Throwable the original exception, not wrapped in an [ExecutionException], when the future failed
 * @throws IOException when there is no result in time
 * @throws InterruptedException when the thread is interrupted while it waits
 */
private fun <T> CompletableFuture<T>.await(time: Duration): T {
    try {
        get(time.toMillis(), TimeUnit.MILLISECONDS)
    } catch (_: ExecutionException) {
        // Thrown below as it is, not wrapped.
    } catch (_: TimeoutException) {
        // Reported below.
    }

    return when (state()) {
        Future.State.SUCCESS -> resultNow()
        Future.State.FAILED -> throw exceptionNow()
        else -> throw IOException("no complete answer within ${time.toMillis() / 1000.0} s")
    }
}

/**
 * Collects the body as bytes. A body larger than [maxBytes] fails as soon as it passes that limit.
 *
 * What passes the limit is not kept, also when more of the body arrives after the subscription was cancelled.
 */
private class Limited(
    private val maxBytes: Long,
) : HttpResponse.BodySubscriber<ByteArray> {
    private val body = ByteArrayOutputStream()
    private var received = 0L
    private val result = CompletableFuture<ByteArray>()
    private lateinit var subscription: Flow.Subscription

    override fun getBody(): CompletionStage<ByteArray> = result

    override fun onSubscribe(subscription: Flow.Subscription) {
        this.subscription = subscription
        subscription.request(Long.MAX_VALUE)
    }

    override fun onNext(item: List<ByteBuffer>) {
        received += item.sumOf { it.remaining().toLong() }
        if (received > maxBytes) {
            subscription.cancel()
            result.completeExceptionally(IOException("the body is larger than $maxBytes bytes"))
            return
        }

        item.forEach { buffer ->
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            body.write(bytes)
        }
    }

    override fun onError(throwable: Throwable) {
        result.completeExceptionally(throwable)
    }

    override fun onComplete() {
        result.complete(body.toByteArray())
    }
}
