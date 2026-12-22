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
package dev.buijs.rialto.io.api

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectory
import kotlin.io.path.writeText

/** Tests that [followLinks] finds the file at the end of the links, even a missing file, and limits their number. */
class FollowLinksTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `what is no link is its own absolute path`() {
        // given
        val file = work.resolve("a.yaml").apply { writeText("x") }

        // expect
        assertThat(file.followLinks()).isEqualTo(file)
        assertThat(work.resolve("missing").followLinks()).isEqualTo(work.resolve("missing"))
        assertThat(Path.of("missing.yaml").followLinks()).isEqualTo(Path.of("missing.yaml").toAbsolutePath())
    }

    @Test
    fun `a link is followed from its own directory, to a relative and to an absolute path`() {
        // given
        val directory = work.resolve("sub").createDirectory()
        val file = directory.resolve("a.yaml").apply { writeText("x") }
        val relative = Files.createSymbolicLink(directory.resolve("relative"), Path.of("a.yaml"))
        val absolute = Files.createSymbolicLink(work.resolve("absolute"), relative)

        // expect
        assertThat(relative.followLinks()).isEqualTo(file)
        assertThat(absolute.followLinks()).isEqualTo(file)
    }

    @ParameterizedTest
    @ValueSource(ints = [39, 40])
    fun `up to 40 links are followed, also to a file that does not exist`(links: Int) {
        // given
        val target = work.resolve("target")

        // expect
        assertThat(chain(links, target).followLinks()).isEqualTo(target)

        // given
        target.writeText("x")

        // expect
        assertThat(work.resolve("link$links").followLinks()).isEqualTo(target)
    }

    @Test
    fun `more than 40 links, or a loop, are too many`() {
        // given
        val long = chain(links = 41, target = work.resolve("target"))
        val loop = work.resolve("loop")
        Files.createSymbolicLink(loop, loop)

        // expect
        listOf(long, loop).forEach { link ->
            assertThatThrownBy { link.followLinks() }
                .isInstanceOf(FileSystemException::class.java)
                .hasMessage("$link: Too many levels of symbolic links")
        }
    }

    /** Creates a chain of [links] links that ends at [target], and returns the first link. */
    private fun chain(
        links: Int,
        target: Path,
    ): Path =
        (1..links).fold(target) { next, number ->
            Files.createSymbolicLink(work.resolve("link$number"), next)
        }
}
