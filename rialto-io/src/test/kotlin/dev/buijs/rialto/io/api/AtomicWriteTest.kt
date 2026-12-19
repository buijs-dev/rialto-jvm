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
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileSystemException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createDirectory
import kotlin.io.path.getPosixFilePermissions
import kotlin.io.path.isRegularFile
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.setPosixFilePermissions
import kotlin.io.path.writeText

/** Tests [writeAtomically]: one step where the file system allows it, through links, and keeping the rights. */
class AtomicWriteTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `a new file is written, and nothing else is left behind`() {
        // given
        val file = work.resolve("out.yaml")

        // when
        file.writeAtomically("new".toByteArray())

        // then
        assertThat(file.readText()).isEqualTo("new")
        assertThat(work.listDirectoryEntries()).containsExactly(file)
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    fun `a new file has the rights of any new file`() {
        // given
        val plain = work.resolve("plain").apply { writeText("x") }
        val file = work.resolve("out.yaml")

        // when
        file.writeAtomically("new".toByteArray())

        // then
        assertThat(file.getPosixFilePermissions()).isEqualTo(plain.getPosixFilePermissions())
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    fun `a file that is replaced keeps its rights`() {
        // given
        val rights = PosixFilePermissions.fromString("rw-rw----")
        val file = work.resolve("out.yaml")
        file.writeText("old")
        file.setPosixFilePermissions(rights)

        // when
        file.writeAtomically("new".toByteArray())

        // then
        assertThat(file.readText()).isEqualTo("new")
        assertThat(file.getPosixFilePermissions()).isEqualTo(rights)
    }

    @Test
    fun `a file that may not be written is not replaced`() {
        // given
        val file = work.resolve("out.yaml")
        file.writeText("old")
        file.toFile().setReadOnly()

        // expect
        assertThatThrownBy { file.writeAtomically("new".toByteArray()) }.isInstanceOf(AccessDeniedException::class.java)
        assertThat(file.readText()).isEqualTo("old")
    }

    @Test
    fun `a directory is never replaced by a file`() {
        // given
        val directory = work.resolve("out").createDirectory()

        // expect
        assertThatThrownBy { directory.writeAtomically("new".toByteArray()) }
            .isInstanceOf(FileSystemException::class.java)
        assertThat(work.listDirectoryEntries()).containsExactly(directory)
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    fun `a device is written to as it is, never replaced by a file`() {
        // given
        val device = Path.of("/dev/null")

        // when
        device.writeAtomically("new".toByteArray())

        // then
        assertThat(device.isRegularFile()).isFalse()
    }

    @Test
    fun `a file system without POSIX rights works as well`() {
        // given
        FileSystems.newFileSystem(work.resolve("files.zip"), mapOf("create" to "true")).use { zip ->
            val file = zip.getPath("/out.yaml")

            // when
            file.writeAtomically("old".toByteArray())
            file.writeAtomically("new".toByteArray())

            // then
            assertThat(file.readText()).isEqualTo("new")
        }
    }

    @Test
    fun `without an atomic rename the file is replaced by a plain one`() {
        // given
        val file = work.resolve("out.yaml")
        file.writeText("old")
        val original = moveFile
        val moves = mutableListOf<List<Any>>()
        moveFile = { from, to, options ->
            moves += options.toList()
            if (StandardCopyOption.ATOMIC_MOVE in options) {
                throw AtomicMoveNotSupportedException(null, null, "no")
            }

            original(from, to, options)
        }

        // when
        try {
            file.writeAtomically("new".toByteArray())
        } finally {
            moveFile = original
        }

        // then
        assertThat(moves).containsExactly(
            listOf(StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING),
            listOf(StandardCopyOption.REPLACE_EXISTING),
        )
        assertThat(file.readText()).isEqualTo("new")
        assertThat(work.listDirectoryEntries()).containsExactly(file)
    }

    @Test
    fun `a file that is a symbolic link stays a link, and its target is written`() {
        // given
        val target = work.resolve("shared").createDirectory().resolve("out.yaml")
        val link = work.resolve("out.yaml")
        Files.createSymbolicLink(link, target)

        // when: the link dangles, then points to the file just written
        link.writeAtomically("first".toByteArray())
        link.writeAtomically("second".toByteArray())

        // then
        assertThat(link.isSymbolicLink()).isTrue()
        assertThat(target.readText()).isEqualTo("second")
        assertThat(work.resolve("shared").listDirectoryEntries()).containsExactly(target)
    }

    @Test
    fun `a loop of links cannot be written`() {
        // given
        val file = work.resolve("out.yaml")
        val other = work.resolve("other.yaml")
        Files.createSymbolicLink(file, other)
        Files.createSymbolicLink(other, file)

        // expect
        assertThatThrownBy { file.writeAtomically("x".toByteArray()) }
            .isInstanceOf(FileSystemException::class.java)
            .hasMessageContaining("Too many levels of symbolic links")
    }
}
