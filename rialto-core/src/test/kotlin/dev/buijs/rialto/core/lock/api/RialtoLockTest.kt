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

package dev.buijs.rialto.core.lock.api

import dev.buijs.rialto.core.sources.remote.RialtoCache
import dev.buijs.rialto.core.utilities.FileLocks
import dev.buijs.rialto.core.utilities.sha256
import dev.buijs.rialto.io.api.writeAtomically
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** Tests the name and the owner of the lock of a contract, reading it, and changing it (K4.5 to K4.7). */
class RialtoLockTest {
    @TempDir
    lateinit var work: Path

    @TempDir
    lateinit var cache: Path

    private val file: Path get() = work.resolve(LOCK)

    private val lock: RialtoLock get() = RialtoLock(file, CONTRACT)

    @BeforeEach
    fun setUp() {
        System.setProperty("rialto.cache", cache.toString())
    }

    @AfterEach
    fun tearDown() {
        System.clearProperty("rialto.cache")
    }

    @TestFactory
    fun `a lock without sources is an empty lock`(): List<DynamicTest> =
        NO_SOURCES.map { text ->
            DynamicTest.dynamicTest("[$text]") {
                // given
                file.writeText(text)

                // expect
                assertThat(lock.read()).isEqualTo(RialtoLock.Content())
            }
        }

    @Test
    fun `no lock is an empty lock`() {
        // expect
        assertThat(lock.read()).isEqualTo(RialtoLock.Content())
        assertThat(lock.file).isEqualTo(file)
    }

    @TestFactory
    fun `a lock that is no lock is unreadable, with the reason`(): List<DynamicTest> =
        NO_LOCKS.map { (text, reason) ->
            DynamicTest.dynamicTest("[$text]") {
                // given
                file.writeText(text)

                // expect
                assertThatThrownBy { lock.read() }
                    .isInstanceOf(RialtoLock.Unreadable::class.java)
                    .hasMessageStartingWith(reason)
            }
        }

    @Test
    fun `a directory, or a file the system cannot read, is unreadable with the reason of the system`() {
        // given
        file.createDirectories()

        // expect
        assertThatThrownBy { lock.read() }
            .isInstanceOf(RialtoLock.Unreadable::class.java)
            .hasMessage("it is a directory")

        // given
        val other = RialtoLock(work.resolve("other.lock").also { it.writeText("sources: {}") }, CONTRACT)
        mockkStatic("kotlin.io.path.PathsKt__PathReadWriteKt")
        try {
            every { other.file.readText() } throws
                java.nio.file.AccessDeniedException(other.file.toString())

            // expect
            assertThatThrownBy { other.read() }
                .isInstanceOf(RialtoLock.Unreadable::class.java)
                .hasMessage("Permission denied")
        } finally {
            unmockkStatic("kotlin.io.path.PathsKt__PathReadWriteKt")
        }
    }

    @Test
    fun `an update writes only a change, and never an empty lock where there was none`() {
        // expect
        assertThat(lock.update { it }).isEqualTo(RialtoLock.Content())
        assertThat(file.exists()).isFalse()

        // given
        val content = RialtoLock.Content(mapOf("https://b" to B, "https://a" to A))

        // expect
        assertThat(lock.update { content }).isEqualTo(content)
        assertThat(file.readText()).endsWith("sources:\n  \"https://a\": \"$A\"\n  \"https://b\": \"$B\"\n")

        // given
        val written = Files.getLastModifiedTime(file)

        // when
        lock.update { it }

        // then
        assertThat(Files.getLastModifiedTime(file)).isEqualTo(written)

        // when
        lock.update { RialtoLock.Content() }

        // then
        assertThat(work.listDirectoryEntries()).isEmpty()
    }

    @Test
    fun `the lock is named after the contract as the directory lists it`() {
        // given
        val contract = work.resolve("Shop.rialto.yaml").createFile()
        val lower = work.resolve("shop.rialto.yaml")

        // expect
        assertThat(RialtoLock.of(contract).contract).isEqualTo("Shop.rialto.yaml")
        assertThat(RialtoLock.of(lower).contract)
            .isEqualTo(if (lower.exists()) "Shop.rialto.yaml" else "shop.rialto.yaml")
        assertThat(RialtoLock.of(work.resolve("missing/a.yaml")).contract).isEqualTo("a.yaml")
    }

    @Test
    fun `a replace writes the content, and removes a lock without sources`() {
        // given
        val content = RialtoLock.Content(mapOf("https://a" to A))

        // when
        lock.replace(content)

        // then
        assertThat(lock.read()).isEqualTo(content)

        // when
        lock.replace(RialtoLock.Content())

        // then
        assertThat(file.exists()).isFalse()

        // when
        lock.replace(RialtoLock.Content())

        // then
        assertThat(file.exists()).isFalse()
    }

    @TestFactory
    fun `a replace leaves a lock that cannot be read, which may be of another contract (K4_5, K4_7)`(): List<DynamicTest> =
        listOf(
            "contract: $CONTRACT\nsources:\n  \"https://a\": \"$A\"\n  \"https://a\": \"$B\"\n",
            "sources:\n  \"https://a\": \"$A\"\n",
            "contract: 5\nsources: {}\n",
            "<<<<<<< HEAD\ncontract: $CONTRACT\n",
        ).map { text ->
            DynamicTest.dynamicTest(text.lines().first()) {
                // given
                file.writeText(text)

                listOf(RialtoLock.Content(), RialtoLock.Content(mapOf("https://a" to A))).forEach { content ->
                    // expect
                    assertThatThrownBy { lock.replace(content) }.isInstanceOf(RialtoLock.Unreadable::class.java)
                    assertThat(file.readText()).isEqualTo(text)
                }
            }
        }

    @Test
    fun `a replace leaves the lock of another contract (K4_7)`() {
        // given
        val text = "contract: other.rialto.yaml\nsources: {}\n"
        file.writeText(text)

        listOf(RialtoLock.Content(), RialtoLock.Content(mapOf("https://a" to A))).forEach { content ->
            // expect
            assertThatThrownBy { lock.replace(content) }
                .isInstanceOf(RialtoLock.Unreadable::class.java)
                .hasMessage("it belongs to other.rialto.yaml")
            assertThat(file.readText()).isEqualTo(text)
        }
    }

    @Test
    fun `a lock with keys of a newer version reads, but is not written`() {
        // given
        val content = RialtoLock.Content(mapOf("https://a" to A))
        val other = RialtoLock.Content(mapOf("https://a" to B))
        val text = RialtoLock.text(CONTRACT, content) + "generators: {fabrio: \"1.0.0\"}\n"
        file.writeText(text)

        // expect: read, and left alone without a change
        assertThat(lock.read()).isEqualTo(content)
        assertThat(lock.update { it }).isEqualTo(content)
        lock.replace(content)
        assertThat(file.readText()).isEqualTo(text)

        listOf<() -> Unit>({
            lock.update { other }
        }, { lock.replace(other) }, { lock.replace(RialtoLock.Content()) }).forEach { write ->
            // expect
            assertThatThrownBy { write() }
                .isInstanceOf(RialtoLock.NewerVersion::class.java)
                .hasMessage("it was written by a newer Rialto, which also locks generators")
            assertThat(file.readText()).isEqualTo(text)
        }
    }

    @Test
    fun `a replace refuses a lock that is a directory`() {
        // given
        file.createDirectories()

        // expect
        assertThatThrownBy { lock.replace(RialtoLock.Content(mapOf("https://a" to A))) }
            .isInstanceOf(RialtoLock.Unreadable::class.java)
            .hasMessageContaining("it is a directory")
    }

    @Test
    fun `the text of a lock is the same bytes for the same content`() {
        // given
        val expected =
            "# Written by Rialto: the SHA-256 of every remote source of the contract (K4). " +
                "Commit this file;\n" +
                "# `rialto sources update` accepts new versions.\n" +
                "contract: \"$CONTRACT\"\n" +
                "sources: {}\n"

        // expect
        assertThat(RialtoLock.text(CONTRACT, RialtoLock.Content())).isEqualTo(expected)
        assertThat(RialtoLock.text("a: \"b\".yaml", RialtoLock.Content(mapOf("https://a" to A))))
            .contains("contract: \"a: \\\"b\\\".yaml\"\n")
            .endsWith("  \"https://a\": \"$A\"\n")
    }

    @TestFactory
    fun `the lock is named after the root of the contract (K4_6)`(): List<DynamicTest> =
        LOCK_NAMES.map { (root, expected) ->
            DynamicTest.dynamicTest("[$root]") {
                // expect
                assertThat(RialtoLock.fileName(root)).isEqualTo(expected)
            }
        }

    @Test
    fun `the lock of a root lies next to it and belongs to it`() {
        // when
        val of = RialtoLock.of(work.resolve("contracts/shipment.rialto.yaml"))

        // then
        assertThat(of.file).isEqualTo(work.resolve("contracts/shipment.rialto.lock").toAbsolutePath())
        assertThat(of.contract).isEqualTo("shipment.rialto.yaml")
    }

    @TestFactory
    fun `a lock that names no contract, or another, is not the lock of this contract (K4_7)`(): List<DynamicTest> =
        FOREIGN_LOCKS.map { (text, reason) ->
            DynamicTest.dynamicTest("[$text]") {
                // given
                file.writeText(text.format(A))

                // expect
                assertThatThrownBy { lock.read() }
                    .isInstanceOf(RialtoLock.Unreadable::class.java)
                    .hasMessage(reason)
            }
        }

    @TestFactory
    fun `a lock without entries needs no contract, and one that names this contract is its lock`(): List<DynamicTest> =
        OWN_LOCKS.map { text ->
            DynamicTest.dynamicTest("[$text]") {
                // given
                file.writeText(text.format(A))

                // expect
                assertThat(lock.read().sources.keys).isSubsetOf("a")
            }
        }

    @Test
    fun `a lock next to a directory that does not exist yet is taken by its path`() {
        // given
        val missing = work.resolve("not/yet/$LOCK")

        // expect
        assertThat(exclusive(missing) { "ran" }).isEqualTo("ran")
    }

    @Test
    fun `a cache that cannot be written fails the change instead of risking another process`() {
        // given
        val notADirectory = work.resolve("cache").createFile()
        System.setProperty("rialto.cache", notADirectory.toString())

        // expect
        assertThatThrownBy { exclusive(file) { } }
            .isInstanceOf(IOException::class.java)
            .hasMessageContaining("cannot create a lock file in")
    }

    @Test
    fun `a lock another holder has in this JVM is waited for`() {
        // given
        val real = work.toRealPath().resolve(LOCK)
        val lockFile =
            cache
                .resolve("locks")
                .createDirectories()
                .resolve(sha256(real.toString().toByteArray()) + ".lck")

        FileChannel
            .open(
                lockFile,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
            ).use { channel ->
                // Another class loader of this JVM: its lock overlaps, so taking it throws until it is released.
                val held = channel.lock()

                // when
                val waiting = CompletableFuture.supplyAsync { exclusive(file) { "ran" } }
                Thread.sleep(100)

                // then
                assertThat(waiting).isNotDone()

                // when
                held.release()

                // then
                assertThat(waiting.get(5, TimeUnit.SECONDS)).isEqualTo("ran")
            }
    }

    @Test
    fun `a lock another run holds too long is given up with a timeout`() {
        FileChannel.open(lockFileOf(file), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use {
                // expect
                assertThatThrownBy {
                    CompletableFuture.supplyAsync { exclusive(file, Duration.ofMillis(100)) { "ran" } }.join()
                }.hasCauseInstanceOf(FileLocks.Timeout::class.java)
                    .hasMessageContaining("another run held it for more than 0 s")
            }
        }
    }

    @Test
    fun `a change nested in a change of the same file is refused, of another file allowed`() {
        // expect
        assertThat(exclusive(file) { exclusive(work.resolve("other.lock")) { "ran" } })
            .isEqualTo("ran")
        assertThatThrownBy { exclusive(file) { exclusive(file) { } } }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageStartingWith("This thread already holds the lock of")

        // and the lock is free again afterward
        assertThat(exclusive(file) { "ran" }).isEqualTo("ran")
    }

    @Test
    fun `a lock that is a symbolic link stays a link, and shares the lock of its target`() {
        // given
        val target = work.resolve("shared").createDirectories().resolve(LOCK)
        Files.createSymbolicLink(file, target)

        // when: the link dangles, then points to the file just written
        lock.update { RialtoLock.Content(mapOf("https://a" to A)) }
        lock.update { RialtoLock.Content(mapOf("https://a" to B)) }

        // then
        assertThat(file.isSymbolicLink()).isTrue()
        assertThat(RialtoLock(target, CONTRACT).read().sources).containsExactlyEntriesOf(mapOf("https://a" to B))
        assertThat(work.resolve("shared").listDirectoryEntries()).containsExactly(target)
        assertThatThrownBy { exclusive(file) { exclusive(target) { } } }
            .isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `a loop of links takes the lock by its path and cannot be written`() {
        // given
        val other = work.resolve("other.lock")
        Files.createSymbolicLink(file, other)
        Files.createSymbolicLink(other, file)

        // expect
        assertThat(exclusive(file) { "ran" }).isEqualTo("ran")
        assertThatThrownBy { file.writeAtomically("x".toByteArray()) }
            .isInstanceOf(java.nio.file.FileSystemException::class.java)
            .hasMessageContaining("Too many levels of symbolic links")
    }

    @Test
    fun `a thread of this process that holds a lock too long is given up with a timeout`() {
        // given
        val release = CountDownLatch(1)
        val holding = CountDownLatch(1)
        val holder =
            CompletableFuture.supplyAsync {
                exclusive(file) {
                    holding.countDown()
                    release.await()
                    "held"
                }
            }

        holding.await()

        // expect
        try {
            assertThatThrownBy {
                CompletableFuture
                    .supplyAsync { exclusive(file, Duration.ofMillis(100)) { "ran" } }
                    .get(5, TimeUnit.SECONDS)
            }.hasCauseInstanceOf(FileLocks.Timeout::class.java)
        } finally {
            release.countDown()
        }

        assertThat(holder.get(5, TimeUnit.SECONDS)).isEqualTo("held")
    }

    @Test
    fun `threads on different files do not wait for each other`() {
        // given
        val release = CountDownLatch(1)
        val holding = CountDownLatch(1)
        val holder =
            CompletableFuture.supplyAsync {
                exclusive(file) {
                    holding.countDown()
                    release.await()
                }
            }

        holding.await()

        // expect
        try {
            val other = CompletableFuture.supplyAsync { exclusive(work.resolve("other.lock")) { "ran" } }
            assertThat(other.get(5, TimeUnit.SECONDS)).isEqualTo("ran")
        } finally {
            release.countDown()
        }

        holder.get(5, TimeUnit.SECONDS)
    }

    @Test
    fun `rebase applies our changes onto the lock another run wrote`() {
        // given
        val base = mapOf("a" to "1", "b" to "1", "c" to "1", "d" to "1")
        val ours = mapOf("a" to "2", "b" to "1", "e" to "1") // a changed, c and d dropped, e added
        val theirs = mapOf("a" to "1", "b" to "3", "c" to "1", "d" to "3", "f" to "1") // b and d changed, f added

        // when
        val rebased = RialtoLock.rebase(base = base, ours = ours, theirs = theirs)

        // then
        assertThat(rebased.conflicts).isEmpty()
        assertThat(rebased.sources).isEqualTo(
            mapOf("a" to "2", "b" to "3", "d" to "3", "e" to "1", "f" to "1"),
        )
    }

    @Test
    fun `rebase reports a source both runs pinned to different hashes, and accepts the same hash`() {
        // when
        val rebased =
            RialtoLock.rebase(
                base = mapOf("a" to "1"),
                ours = mapOf("a" to "2", "b" to "1"),
                theirs = mapOf("a" to "3", "b" to "1"),
            )

        // then
        assertThat(rebased.conflicts).containsExactly("a")
    }

    @Test
    fun `a merge writes the change of a run onto the lock as it is now`() {
        // given: this run read a at A; another run has pinned b since
        lock.update { RialtoLock.Content(mapOf("https://a" to A, "https://b" to B)) }

        // when
        val merged = lock.merge(base = mapOf("https://a" to A), next = mapOf("https://a" to B))

        // then
        assertThat(merged).isEqualTo(RialtoLock.Merge.Merged)
        assertThat(lock.read().sources).isEqualTo(mapOf("https://a" to B, "https://b" to B))
    }

    @Test
    fun `a merge writes nothing when another run pinned the same source to another hash`() {
        // given: this run read a at A and pins it to B; another run has pinned it to C since
        val c = sha256("c".toByteArray())
        lock.update { RialtoLock.Content(mapOf("https://a" to c)) }
        val before = file.readText()

        // when
        val merged = lock.merge(base = mapOf("https://a" to A), next = mapOf("https://a" to B))

        // then
        assertThat(merged).isEqualTo(RialtoLock.Merge.Conflict(setOf("https://a")))
        assertThat(file.readText()).isEqualTo(before)
    }

    @Test
    fun `a copy pins the same sources for the other contract, and replaces its earlier pins (K4_7)`() {
        // given
        val pins = RialtoLock.Content(mapOf("https://a" to A))
        lock.replace(pins)
        val output = work.resolve("bundled.rialto.yaml")
        RialtoLock.of(output).replace(RialtoLock.Content(mapOf("https://b" to B)))

        // when
        val findings = RialtoLock.copy(from = work.resolve(CONTRACT), to = output)

        // then
        assertThat(findings).isEmpty()
        assertThat(RialtoLock.of(output).read()).isEqualTo(pins)
        assertThat(lock.read()).isEqualTo(pins)
    }

    @Test
    fun `a copy without pins or without a contract to copy from removes the earlier lock`() {
        // given
        val output = work.resolve("bundled.rialto.yaml")

        listOf(work.resolve(CONTRACT), null).forEach { from ->
            RialtoLock.of(output).replace(RialtoLock.Content(mapOf("https://b" to B)))

            // when
            val findings = RialtoLock.copy(from = from, to = output)

            // then
            assertThat(findings).isEmpty()
            assertThat(RialtoLock.of(output).file.exists()).isFalse()
        }
    }

    @Test
    fun `a copy to a contract with the same lock file is an error, unless there are no pins (K4_7)`() {
        // given: the same lock by another path
        val root = work.resolve(CONTRACT)
        val output = work.resolve("./contract.yaml")

        // expect
        assertThat(RialtoLock.copy(from = root, to = output)).isEmpty()

        // given
        lock.replace(RialtoLock.Content(mapOf("https://a" to A)))

        // when
        val findings = RialtoLock.copy(from = root, to = output)

        // then
        assertThat(findings.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-K010 The lock of the output cannot be written: it is the lock of $CONTRACT",
        )
        assertThat(lock.read().sources).containsOnlyKeys("https://a")
    }

    @Test
    fun `a copy to a contract with the same lock file is an error when that lock names the first contract (K4_7)`() {
        // given: no pins, but the output could not read this lock
        val root = work.resolve(CONTRACT)
        val text = "contract: $CONTRACT\nsources: {}\n"
        file.writeText(text)

        // when
        val findings = RialtoLock.copy(from = root, to = root.resolveSibling("contract.json"))

        // then
        assertThat(findings.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-K010 The lock of the output cannot be written: it belongs to $CONTRACT",
        )
        assertThat(file.readText()).isEqualTo(text)

        // given
        file.writeText("sources: {}\n")

        // expect
        assertThat(RialtoLock.copy(from = root, to = root.resolveSibling("contract.json"))).isEmpty()
    }

    @Test
    fun `the target of a copy is the lock of the output, unless the contract has that same lock`() {
        // given
        val root = work.resolve(CONTRACT)
        val output = work.resolve("bundled.rialto.yaml")

        // expect
        assertThat(RialtoLock.targetOf(from = root, to = output)).isEqualTo(RialtoLock.of(output).file)
        assertThat(RialtoLock.targetOf(from = null, to = root)).isEqualTo(RialtoLock.of(root).file)
        assertThat(RialtoLock.targetOf(from = root, to = work.resolve("./contract.yaml"))).isNull()
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    fun `a copy to a contract with the same lock file through a linked directory keeps that lock (K4_7)`() {
        // given: a lock with only a comment
        val directory = work.resolve("directory").createDirectories()
        val root = directory.resolve("contract.yaml")
        val output = Files.createSymbolicLink(work.resolve("link"), directory).resolve("contract.json")
        val shared = RialtoLock.of(root)
        shared.file.writeText("# mine\n")

        // expect
        assertThat(RialtoLock.copy(from = root, to = output)).isEmpty()
        assertThat(shared.file.readText()).isEqualTo("# mine\n")

        // given
        shared.replace(RialtoLock.Content(mapOf("https://a" to A)))

        // expect
        assertThat(RialtoLock.copy(from = root, to = output).map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-K010 The lock of the output cannot be written: it is the lock of contract.yaml",
        )
        assertThat(shared.read().sources).containsOnlyKeys("https://a")
    }

    @Test
    fun `a copy reports a lock that cannot be read or written`() {
        // given
        val root = work.resolve(CONTRACT)
        val output = work.resolve("bundled.rialto.yaml")
        file.writeText("- a")

        // when
        val unreadable = RialtoLock.copy(from = root, to = output)

        // then
        assertThat(unreadable.map { "${it.id} ${it.message} ${it.location.file.name}" })
            .containsExactly("RIALTO-K010 Cannot read the lock $file: not a mapping $LOCK")

        // given: a directory in the place of the lock of the output
        file.deleteIfExists()
        lock.replace(RialtoLock.Content(mapOf("https://a" to A)))
        RialtoLock.of(output).file.createDirectories()

        // when
        val unwritable = RialtoLock.copy(from = root, to = output)

        // then
        assertThat(unwritable.map { "${it.id} ${it.message} ${it.location.file.name}" }).containsExactly(
            "RIALTO-K010 The lock of the output cannot be written: it is a directory bundled.rialto.lock",
        )
    }

    /** Runs [action] under [FileLocks.exclusive], with the lock files in the cache, where [RialtoLock] keeps them. */
    private fun <T> exclusive(
        file: Path,
        timeout: Duration = FileLocks.TIMEOUT,
        action: () -> T,
    ): T = FileLocks.exclusive(file, RialtoCache.locks(), timeout, action)

    private fun lockFileOf(file: Path): Path =
        cache
            .resolve("locks")
            .createDirectories()
            .resolve(
                sha256(
                    file
                        .toAbsolutePath()
                        .parent
                        .toRealPath()
                        .resolve(file.name)
                        .toString()
                        .toByteArray(),
                ) + ".lck",
            )

    private companion object {
        val A = sha256("a".toByteArray())
        val B = sha256("b".toByteArray())
        const val CONTRACT = "contract.rialto.yaml"
        const val LOCK = "contract.rialto.lock"

        /** Texts of a lock without sources. */
        val NO_SOURCES = listOf("", "# only a comment", "~", "sources:", "sources: ~")

        /** Texts that are no lock, each with the start of the reason it is unreadable. */
        val NO_LOCKS =
            listOf(
                "- a" to "not a mapping",
                "sources: [a]" to "sources is not a mapping",
                "sources: {a: 1}" to "the hash of a is not a SHA-256 in lower-case hex",
                "sources: {a: abc}" to "the hash of a is not a SHA-256 in lower-case hex",
                "sources: [unclosed" to "not valid YAML: ",
            )

        /** Roots of a contract, each with the name of its lock (K4.6). */
        val LOCK_NAMES =
            listOf(
                "shipment.rialto.yaml" to "shipment.rialto.lock",
                "shipment.rialto.yml" to "shipment.rialto.lock",
                "shipment.rialto.json" to "shipment.rialto.lock",
                "shipment.yaml" to "shipment.rialto.lock",
                "shipment.json" to "shipment.rialto.lock",
                "shipment" to "shipment.rialto.lock",
                "shipment.rialto" to "shipment.rialto.lock",
                "api.txt" to "api.txt.rialto.lock",
                "a.yaml.json" to "a.yaml.rialto.lock",
                ".rialto.yaml" to ".rialto.lock",
            )

        /** Locks that are not the lock of [CONTRACT], with `%s` for a hash, each with the reason (K4.7). */
        val FOREIGN_LOCKS =
            listOf(
                "sources: {a: %s}" to "it names no contract",
                "contract: other.rialto.yaml\nsources: {a: %s}" to "it belongs to other.rialto.yaml",
                "contract: Contract.rialto.yaml\nsources: {}" to "it belongs to Contract.rialto.yaml",
                "contract: [a]\nsources: {}" to "contract is not a file name",
            )

        /** Locks of [CONTRACT], with `%s` for a hash. One has no entries and the other names the contract. */
        val OWN_LOCKS = listOf("sources: {}", "contract: contract.rialto.yaml\nsources: {a: %s}")
    }
}
