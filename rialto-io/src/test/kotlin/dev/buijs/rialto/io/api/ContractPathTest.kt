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
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.InvalidPathException
import java.nio.file.Path

/** Tests the relative paths that contracts and diagnostics use, and how such paths are relocated. */
class ContractPathTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `a file below the directory is its path from there, with slashes`() {
        // expect
        assertThat(relativePath(Path.of("/a/b"), Path.of("/a/b/c/d.yaml"))).isEqualTo("c/d.yaml")
    }

    @Test
    fun `a file outside the directory climbs out of it`() {
        // expect
        assertThat(relativePath(Path.of("/a/b/build/rialto"), Path.of("/a/b/c.yaml"))).isEqualTo("../../c.yaml")
    }

    @Test
    fun `the directory itself is the empty path`() {
        // expect
        assertThat(relativePath(Path.of("/a/b"), Path.of("/a/b"))).isEmpty()
    }

    @Test
    fun `both paths are normalized first`() {
        // expect
        assertThat(relativePath(Path.of("/a/./b/../b"), Path.of("/a/b/c/../d.yaml"))).isEqualTo("d.yaml")
    }

    @Test
    fun `relative paths are read from the working directory`() {
        // expect
        assertThat(relativePath(Path.of("x"), Path.of("x/y/z.yaml"))).isEqualTo("y/z.yaml")
        assertThat(relativePath(Path.of("x"), Path.of("x/y/z.yaml").toAbsolutePath())).isEqualTo("y/z.yaml")
    }

    @Test
    fun `a file on another root, such as another drive, is its absolute path, with slashes`() {
        // given: a file system of its own, as another drive is on Windows
        FileSystems.newFileSystem(work.resolve("root.zip"), mapOf("create" to "true")).use { other ->
            // expect
            assertThat(relativePath(Path.of("/a/b"), other.getPath("/x/y.yaml"))).isEqualTo("/x/y.yaml")
            assertThat(relocatedPath("*.sql", other.getPath("/x"), Path.of("/a"))).isEqualTo("/x/*.sql")
            assertThat(relocatedPath("*.sql", other.getPath("/"), Path.of("/a"))).isEqualTo("/*.sql")
            assertThat(relocatedPath(".", other.getPath("/"), Path.of("/a"))).isEqualTo("/")
        }
    }

    @Test
    fun `a local path is absolute and normalized, from the directory`() {
        // given
        val directory = Path.of("/a/b")

        // expect
        assertThat(localPath(directory, "../c/./d.yaml")).isEqualTo(Path.of("/a/c/d.yaml").toAbsolutePath())
        assertThat(localPath(directory, "")).isEqualTo(directory.toAbsolutePath())
        assertThat(localPath(Path.of("x"), "y.yaml")).isEqualTo(Path.of("x/y.yaml").toAbsolutePath())
        assertThat(localPath(directory, work.toString())).isEqualTo(work)
    }

    @Test
    fun `what is no path is an error with the reason and the cause`() {
        // expect
        assertThatThrownBy { localPath(Path.of("/a"), "a${Char(0)}") }
            .isInstanceOf(IOException::class.java)
            .hasCauseInstanceOf(InvalidPathException::class.java)
            .satisfies({ e -> assertThat(e.message).isEqualTo((e.cause as InvalidPathException).reason) })
    }

    @Test
    fun `a relocated path names the same file from the new directory`() {
        // expect
        assertThat(relocatedPath("c/d.yaml", Path.of("/a/b"), Path.of("/a/out"))).isEqualTo("../b/c/d.yaml")
        assertThat(relocatedPath("../d.yaml", Path.of("/a/b"), Path.of("/a"))).isEqualTo("d.yaml")
    }

    @Test
    fun `a relocated pattern moves only the directory before its first star`() {
        // expect
        assertThat(relocatedPath("db/*.sql", Path.of("/a/b"), Path.of("/a/out"))).isEqualTo("../b/db/*.sql")
        assertThat(relocatedPath("db/**/v*/x.sql", Path.of("/a"), Path.of("/a/b"))).isEqualTo("../db/**/v*/x.sql")
        assertThat(relocatedPath("*.sql", Path.of("/a/b"), Path.of("/a/b"))).isEqualTo("*.sql")
    }

    @Test
    fun `a relocated pattern at the root still starts there`() {
        // expect
        assertThat(relocatedPath("/*.sql", Path.of("/a/b"), Path.of("/a/out"))).isEqualTo("../../*.sql")
        assertThat(relocatedPath("/db*/x.sql", Path.of("/a/b"), Path.of("/"))).isEqualTo("db*/x.sql")
    }

    @Test
    fun `the new directory itself is a dot, as a contract has no empty path`() {
        // expect
        assertThat(relocatedPath(".", Path.of("/a/b"), Path.of("/a/b"))).isEqualTo(".")
        assertThat(relocatedPath("out", Path.of("/a"), Path.of("/a/out"))).isEqualTo(".")
    }

    @Test
    fun `what is no path stays as it is written`() {
        // expect
        assertThat(relocatedPath("a\u0000/*.sql", Path.of("/a"), Path.of("/b"))).isEqualTo("a\u0000/*.sql")
    }
}
