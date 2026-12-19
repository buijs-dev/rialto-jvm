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
 * The limits of one fetch: the whole of it, body included, takes at most [time], and the body has at most [maxBytes].
 *
 * A server that stalls, or that never stops sending, would otherwise hang a build or fill its memory.
 */
internal data class FetchLimits(
    val time: Duration = Duration.ofMinutes(2),
    val maxBytes: Long = 64L * 1024 * 1024,
)

/**
 * Fetches [url] over HTTP and returns its body.
 *
 * Throws on a failure, on a status other than 200 ([IllegalStateException]), or when the fetch exceeds [limits].
 * Redirects are followed, but never from `https` to `http` (K4.4). This is the default of
 * [RemoteAccess.fetch][dev.buijs.rialto.core.api.sources.RemoteAccess.fetch].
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

    val response = client.sendAsync(request) { Limited(limits.maxBytes) }
    val answer =
        try {
            response.await(limits.time)
        } finally {
            // Stops a fetch that is still running, rather than waiting for it as close would.
            response.cancel(true)
            client.shutdownNow()
        }

    check(answer.statusCode() == 200) { "HTTP ${answer.statusCode()}" }
    return answer.body()
}

/**
 * Returns the result, waiting at most [time].
 *
 * Throws what the fetch failed with, unwrapped, or an [IOException] when it did not end in time.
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

/** Collects the body as bytes, of at most [maxBytes]; a larger body fails as soon as it passes the limit. */
private class Limited(
    private val maxBytes: Long,
) : HttpResponse.BodySubscriber<ByteArray> {
    private val body = ByteArrayOutputStream()
    private val result = CompletableFuture<ByteArray>()
    private lateinit var subscription: Flow.Subscription

    override fun getBody(): CompletionStage<ByteArray> = result

    override fun onSubscribe(subscription: Flow.Subscription) {
        this.subscription = subscription
        subscription.request(Long.MAX_VALUE)
    }

    override fun onNext(item: List<ByteBuffer>) {
        item.forEach { buffer ->
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            body.write(bytes)
        }

        if (body.size() > maxBytes) {
            subscription.cancel()
            result.completeExceptionally(IOException("the body is larger than $maxBytes bytes"))
        }
    }

    override fun onError(throwable: Throwable) {
        result.completeExceptionally(throwable)
    }

    override fun onComplete() {
        result.complete(body.toByteArray())
    }
}
