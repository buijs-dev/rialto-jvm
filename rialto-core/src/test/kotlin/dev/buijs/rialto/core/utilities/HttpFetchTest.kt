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

import com.sun.net.httpserver.HttpServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.time.Duration

/** Tests [httpFetch], the network fetch of remote sources, against a server on the loopback interface. */
class HttpFetchTest {
    private lateinit var server: HttpServer

    private fun uri(path: String) = URI.create("http://127.0.0.1:${server.address.port}$path")

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/api.json") { exchange ->
            val body = """{"openapi": "3.1.0"}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        server.createContext("/moved") { exchange ->
            exchange.responseHeaders.add("Location", "/api.json")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }

        server.createContext("/large") { exchange ->
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { out -> repeat(8) { out.write(ByteArray(1024)) } }
        }

        server.createContext("/slow") { exchange ->
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { out ->
                repeat(50) {
                    out.write(' '.code)
                    out.flush()
                    Thread.sleep(100)
                }
            }
        }

        server.createContext("/missing") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }

        server.createContext("/failing") { exchange ->
            exchange.sendResponseHeaders(500, 0)
            exchange.responseBody.use { out -> repeat(8) { out.write(ByteArray(1024)) } }
        }

        server.start()
    }

    @AfterEach
    fun stop() = server.stop(0)

    @Test
    fun `returns the body of a 200 response, also after a redirect`() {
        // when
        val direct = String(httpFetch(uri("/api.json")))
        val redirected = String(httpFetch(uri("/moved")))

        // then
        assertThat(direct).isEqualTo("""{"openapi": "3.1.0"}""")
        assertThat(redirected).isEqualTo("""{"openapi": "3.1.0"}""")
    }

    @Test
    fun `throws on a body larger than the limit, also without a length up front`() {
        // expect
        assertThatThrownBy { httpFetch(uri("/large"), FetchLimits(maxBytes = 4096)) }
            .hasMessage("the body is larger than 4096 bytes")
        assertThat(httpFetch(uri("/large"), FetchLimits(maxBytes = 8192))).hasSize(8192)
    }

    @Test
    fun `throws when the whole fetch takes longer than the limit, also when bytes keep coming`() {
        // given
        val started = System.nanoTime()

        // expect
        assertThatThrownBy { httpFetch(uri("/slow"), FetchLimits(time = Duration.ofMillis(500))) }
            .hasMessage("no complete answer within 0.5 s")
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3))
    }

    @Test
    fun `the limits are two minutes and 64 MiB by default`() {
        // expect
        assertThat(FetchLimits()).isEqualTo(FetchLimits(time = Duration.ofMinutes(2), maxBytes = 64L * 1024 * 1024))
    }

    @Test
    fun `throws on any other status`() {
        // expect
        assertThatThrownBy { httpFetch(uri("/missing")) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("HTTP 404")
    }

    @Test
    fun `does not read the body of any other status`() {
        // expect: a body that is read would be larger than the limit
        assertThatThrownBy { httpFetch(uri("/failing"), FetchLimits(maxBytes = 4096)) }.hasMessage("HTTP 500")
    }
}
