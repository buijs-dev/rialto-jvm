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

package dev.buijs.rialto.core.sources.remote

import dev.buijs.rialto.core.utilities.sha256
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.io.path.createDirectories
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.readBytes
import kotlin.io.path.setLastModifiedTime
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText

/** Tests the location of the cache, and how it stores remote sources by content. */
class RialtoCacheTest {
    @TempDir
    lateinit var cache: Path

    private fun <T> inCache(action: () -> T): T {
        System.setProperty("rialto.cache", cache.toString())
        return try {
            action()
        } finally {
            System.clearProperty("rialto.cache")
        }
    }

    @Test
    fun `the cache lies in the system property, else the environment variable, else the home directory`() {
        // given: on Windows a path without a drive is not absolute, so the cache adds the drive
        val property = Path.of("/p").toAbsolutePath()
        val environment = Path.of("/e").toAbsolutePath()

        // expect
        assertThat(RialtoCache.dir(property = "/p", environment = "/e", home = "/h")).isEqualTo(property)
        assertThat(RialtoCache.dir(property = null, environment = "/e", home = "/h")).isEqualTo(environment)
        assertThat(
            RialtoCache.dir(property = null, environment = null, home = "/h"),
        ).isEqualTo(Path.of("/h/.cache/rialto"))
        assertThat(inCache { RialtoCache.dir() }).isEqualTo(cache)
        // An empty or blank value, as a CI variable that is not set gives, is no directory: not the working one.
        assertThat(
            RialtoCache.dir(property = "", environment = " ", home = "/h"),
        ).isEqualTo(Path.of("/h/.cache/rialto"))
        assertThat(RialtoCache.dir(property = " ", environment = "/e", home = "/h")).isEqualTo(environment)
        assertThat(inCache { RialtoCache.locks() }).isEqualTo(cache.resolve("locks"))
        // A relative path is made absolute, so it is clear which directory the cache is.
        assertThat(RialtoCache.dir(property = "c", environment = null, home = "/h"))
            .isEqualTo(Path.of("c").toAbsolutePath())
    }

    @Test
    fun `a stored document is found by its hash and file name`() {
        // given
        val body = "{}".toByteArray()
        val hash = sha256(body)

        inCache {
            // when
            val file = RialtoCache.store(hash, "api.json", body)

            // then
            assertThat(file).isEqualTo(cache.resolve("sha256/$hash/api.json"))
            assertThat(file.readBytes()).isEqualTo(body)
            assertThat(RialtoCache.cached(hash, "api.json")).isEqualTo(file)
        }
    }

    @Test
    fun `a document that is there already is not written again, and one that is damaged is`() {
        // given
        val body = "{}".toByteArray()
        val hash = sha256(body)

        inCache {
            val file = RialtoCache.store(hash, "api.json", body)
            val written = FileTime.fromMillis(0)
            file.setLastModifiedTime(written)

            // when
            val again = RialtoCache.store(hash, "api.json", body)

            // then
            assertThat(again).isEqualTo(file)
            assertThat(file.getLastModifiedTime()).isEqualTo(written)

            // when
            file.writeBytes("{ }".toByteArray())
            RialtoCache.store(hash, "api.json", body)

            // then
            assertThat(file.readBytes()).isEqualTo(body)
        }
    }

    @Test
    fun `a cached document that cannot be read is not found, so it is fetched again`() {
        // given
        val hash = sha256("{}".toByteArray())

        inCache {
            // when: a directory where the document should be
            cache.resolve("sha256/$hash/api.json").createDirectories()

            // then
            assertThat(RialtoCache.cached(hash, "api.json")).isNull()
        }
    }

    @Test
    fun `a document that is missing, or whose content no longer has its hash, is not found`() {
        // given
        val hash = sha256("{}".toByteArray())

        inCache {
            // expect
            assertThat(RialtoCache.cached(hash, "api.json")).isNull()

            // when
            RialtoCache.store(hash, "api.json", "{}".toByteArray()).writeBytes("{ }".toByteArray())

            // then
            assertThat(RialtoCache.cached(hash, "api.json")).isNull()
        }
    }

    @Test
    fun `keeps cache file names inside their directory`() {
        // expect
        assertThat(RialtoCache.nameOf("https://x.example/a/openapi.json?v=2")).isEqualTo("openapi.json")
        assertThat(RialtoCache.nameOf("https://x.example/a/..")).isEqualTo("source")
        assertThat(RialtoCache.nameOf("https://x.example/")).isEqualTo("source")
        assertThat(RialtoCache.nameOf("https://x.example/a%2F..%2Fb")).isEqualTo("a_2F.._2Fb")
    }

    @ParameterizedTest
    @CsvSource("con, _con", "NUL.json, _NUL.json", "com1.tar.gz, _com1.tar.gz", "console.json, console.json")
    fun `a cache file has no name that Windows keeps for a device`(
        segment: String,
        name: String,
    ) {
        // expect
        assertThat(RialtoCache.nameOf("https://x.example/$segment")).isEqualTo(name)
    }

    @Test
    fun `keeps the end of a long file name, so a file system takes it`(
        @TempDir
        cache: Path,
    ) {
        // given
        val name = RialtoCache.nameOf("https://x.example/${"a".repeat(300)}.json")

        // when
        val file = cache.resolve(name)
        file.writeText("{}")

        // then
        assertThat(name).endsWith("aaa.json").hasSize(100)
        assertThat(RialtoCache.nameOf("https://x.example/${"a".repeat(95)}.json")).hasSize(100)
        assertThat(file).exists()
    }
}
