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
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileSystemException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.io.path.createDirectories
import kotlin.io.path.createDirectory
import kotlin.io.path.fileSize
import kotlin.io.path.getPosixFilePermissions
import kotlin.io.path.isRegularFile
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.setPosixFilePermissions
import kotlin.io.path.writeText

/** Tests that [writeAtomically] writes in one step where possible, follows links and keeps the rights of a file. */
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
        val moves = mutableListOf<List<Any>>()
        val moveFile: MoveFile = { from, to, options ->
            moves += options.toList()
            if (StandardCopyOption.ATOMIC_MOVE in options) {
                throw AtomicMoveNotSupportedException(null, null, "no")
            }

            Files.move(from, to, *options)
        }

        // when
        file.writeAtomically("new".toByteArray(), moveFile)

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
    @DisabledOnOs(OS.WINDOWS)
    fun `a link with dots goes up from where a linked directory is, not from its name`() {
        // given: a/b/link points up from b, which work/shortcut stands for
        val directory = work.resolve("a/b").createDirectories()
        Files.createSymbolicLink(work.resolve("shortcut"), directory)
        Files.createSymbolicLink(directory.resolve("link.yaml"), Path.of("../out.yaml"))

        // when
        work.resolve("shortcut/link.yaml").writeAtomically("new".toByteArray())

        // then
        assertThat(work.resolve("a/out.yaml").readText()).isEqualTo("new")
        assertThat(work.resolve("out.yaml")).doesNotExist()
    }

    @Test
    fun `a move of a file in use is tried again, and one that cannot succeed is not`() {
        // given: Windows reports a sharing violation as an exception without a class of its own
        val file = work.resolve("out.yaml")
        val failures = ArrayDeque<IOException>(listOf(FileSystemException("out.yaml", null, "used by another process")))
        val moveFile: MoveFile = { from, to, options ->
            failures.removeFirstOrNull()?.let { throw it }
            Files.move(from, to, *options)
        }

        // when
        file.writeAtomically("new".toByteArray(), moveFile)

        // then
        assertThat(file.readText()).isEqualTo("new")

        // given
        failures += NoSuchFileException("out.yaml")

        // expect
        assertThatThrownBy { file.writeAtomically("newer".toByteArray(), moveFile) }
            .isInstanceOf(NoSuchFileException::class.java)
        assertThat(failures).isEmpty()
    }

    @Test
    fun `a move that the system denies is tried again, for a moment`() {
        // given
        val file = work.resolve("out.yaml")
        var denials = 2
        val moveFile: MoveFile = { from, to, options ->
            if (denials-- > 0) {
                throw AccessDeniedException(to.toString())
            }

            Files.move(from, to, *options)
        }

        // when
        file.writeAtomically("new".toByteArray(), moveFile)

        // then
        assertThat(file.readText()).isEqualTo("new")

        // given: denied for good
        denials = Int.MAX_VALUE

        // expect
        assertThatThrownBy { file.writeAtomically("newer".toByteArray(), moveFile) }
            .isInstanceOf(AccessDeniedException::class.java)
        assertThat(file.readText()).isEqualTo("new")
        assertThat(work.listDirectoryEntries()).containsExactly(file)
    }

    @Test
    fun `a write that fails does not touch another at the same time`() {
        // given: a move that fails only once the other write is done
        val failing = work.resolve("failing.yaml")
        val other = work.resolve("other.yaml")
        val started = CountDownLatch(1)
        val otherDone = CountDownLatch(1)
        val failure = AtomicReference<Throwable>()
        val writer =
            thread {
                val outcome =
                    runCatching {
                        failing.writeAtomically("x".toByteArray()) { _, _, _ ->
                            started.countDown()
                            otherDone.await(10, TimeUnit.SECONDS)
                            throw IOException("disk gone")
                        }
                    }

                failure.set(outcome.exceptionOrNull())
            }

        // when
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue()
        other.writeAtomically("new".toByteArray())
        otherDone.countDown()
        writer.join()

        // then
        assertThat(failure.get()).hasMessage("disk gone")
        assertThat(other.readText()).isEqualTo("new")
        assertThat(work.listDirectoryEntries()).containsExactly(other)
    }

    @Test
    fun `a failed write is reported as it is, with the failure to clean up after it`() {
        // given: a move that puts a directory that is not empty in the place of the temporary file
        val file = work.resolve("out.yaml").apply { writeText("old") }
        val moveFile: MoveFile = { from, _, _ ->
            Files.delete(from)
            from.createDirectory().resolve("child").writeText("x")
            throw IOException("disk gone")
        }

        // expect
        assertThatThrownBy { file.writeAtomically("new".toByteArray(), moveFile) }
            .hasMessage("disk gone")
            .satisfies({ e -> assertThat(e.suppressed.single()).isInstanceOf(DirectoryNotEmptyException::class.java) })
        assertThat(file.readText()).isEqualTo("old")
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    fun `the temporary file of a replacement is for its owner only before it has any content`() {
        // given
        val file = work.resolve("out.yaml").apply { writeText("old") }
        file.setPosixFilePermissions(PosixFilePermissions.fromString("rw-r-----"))
        val plain = work.resolve("plain").apply { writeText("x") }

        // when
        val replacing = createTemporary(file)
        val creating = createTemporary(work.resolve("new.yaml"))

        // then
        assertThat(PosixFilePermissions.toString(replacing.getPosixFilePermissions())).isEqualTo("rw-------")
        assertThat(replacing.fileSize()).isZero()
        assertThat(creating.getPosixFilePermissions()).isEqualTo(plain.getPosixFilePermissions())
    }

    @Test
    fun `a file with the longest name there is can be replaced`() {
        // given
        val file = work.resolve("a".repeat(LONGEST_NAME))
        file.writeText("old")

        // when
        file.writeAtomically("new".toByteArray())

        // then
        assertThat(file.readText()).isEqualTo("new")
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    fun `a link to a pipe is written to, and the pipe stays`() {
        // given
        val pipe = work.resolve("pipe")
        assertThat(ProcessBuilder("mkfifo", pipe.toString()).start().waitFor()).isZero()
        val link = Files.createSymbolicLink(work.resolve("link"), pipe)
        val read = AtomicReference<String>()
        val reader = thread { read.set(pipe.readText()) }

        // when
        link.writeAtomically("new".toByteArray())

        // then
        reader.join()
        assertThat(read.get()).isEqualTo("new")
        assertThat(pipe.isRegularFile()).isFalse()
        assertThat(work.listDirectoryEntries()).containsExactlyInAnyOrder(pipe, link)
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `a pipe of a process, as dev stdout is, is written to although its link names no file`() {
        // given: /proc/<pid>/fd/0 links to a name such as pipe:[123]
        val process = ProcessBuilder("cat").start()
        val input = Path.of("/proc/${process.pid()}/fd/0")

        // when
        input.writeAtomically("new".toByteArray())
        process.outputStream.close()

        // then
        assertThat(process.inputStream.bufferedReader().readText()).isEqualTo("new")
        assertThat(process.waitFor()).isZero()
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `a move that Windows denies because the old file is open is tried again`() {
        replacesWhileOpen { _, to -> to }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `a move that Windows denies because the temporary file is open, as a virus scanner does, is tried again`() {
        replacesWhileOpen { from, _ -> from }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `a file that another reads is replaced once it is closed`() {
        // given: java.io opens a file so that Windows does not let it be replaced
        val file = work.resolve("out.yaml")
        file.writeText("old")
        val reader = FileInputStream(file.toFile())
        val closing =
            thread {
                Thread.sleep(50)
                reader.close()
            }

        // when
        file.writeAtomically("new".toByteArray())

        // then
        closing.join()
        assertThat(file.readText()).isEqualTo("new")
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

    /**
     * Checks that a file is replaced although the first move is denied, with the exception that Windows itself gives.
     *
     * @param inUse returns the file that is open during that first move, which is the temporary or the old file
     */
    private fun replacesWhileOpen(inUse: (from: Path, to: Path) -> Path) {
        // given: java.io opens a file so that Windows does not let it be moved or replaced
        val file = work.resolve("out.yaml").apply { writeText("old") }
        val denials = mutableListOf<IOException>()
        val moveFile: MoveFile = { from, to, options ->
            if (denials.isEmpty()) {
                FileInputStream(inUse(from, to).toFile()).use {
                    denials += assertThrows<IOException> { Files.move(from, to, *options) }
                }

                throw denials.single()
            }

            Files.move(from, to, *options)
        }

        // when
        file.writeAtomically("new".toByteArray(), moveFile)

        // then
        assertThat(denials).hasSize(1)
        assertThat(file.readText()).isEqualTo("new")
        assertThat(work.listDirectoryEntries()).containsExactly(file)
    }

    private companion object {
        /** The highest number of characters in a file name on the usual file systems of Linux, macOS and Windows. */
        const val LONGEST_NAME = 255
    }
}
