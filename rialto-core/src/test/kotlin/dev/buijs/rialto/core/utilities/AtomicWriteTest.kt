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

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.nio.file.AccessDeniedException
import java.nio.file.FileSystemException
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createDirectory
import kotlin.io.path.getPosixFilePermissions
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.setPosixFilePermissions
import kotlin.io.path.writeText

/**
 * Tests [writeAtomically].
 *
 * That it follows links and replaces the file in one step is tested with the lock, in `RialtoLockTest`.
 */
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
}
