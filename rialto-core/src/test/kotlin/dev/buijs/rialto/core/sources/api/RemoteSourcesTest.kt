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

package dev.buijs.rialto.core.sources.api

import dev.buijs.rialto.core.contract.api.ContractValidator
import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Location
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.diagnostics.api.valueOrFail
import dev.buijs.rialto.core.lock.api.RialtoLock
import dev.buijs.rialto.core.resourcePath
import dev.buijs.rialto.core.sources.remote.RialtoCache
import dev.buijs.rialto.core.utilities.FileLocks
import dev.buijs.rialto.core.utilities.sha256
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.net.URI
import java.nio.channels.FileChannel
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Duration
import java.util.concurrent.CompletableFuture
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.writeText

class RemoteSourcesTest {
    @TempDir
    lateinit var work: Path

    @TempDir
    lateinit var cache: Path

    private val url = URL

    private val shipment = resourcePath("/shipment")

    private var served: ByteArray? = null

    private var fetched = 0

    private lateinit var contract: Path

    private lateinit var fetch: (URI) -> ByteArray

    private var lockTimeout = FileLocks.TIMEOUT

    /** Returns the remote source as [fetch] serves it, and fails as a network does when there is none. */
    private fun servedBytes(): ByteArray = served ?: error("offline")

    /** Remote sources served by [fetch], with no network. */
    private val access get() = RemoteAccess(fetch = { fetch(it) }, lockTimeout = lockTimeout)

    private val lockFile: Path get() = RialtoLock.of(contract).file

    private val hint = "Repair or remove shipment.rialto.lock, then run `rialto sources update`"

    private val otherVersion = sha256("another version".toByteArray())

    @BeforeEach
    fun setUp() {
        System.setProperty("rialto.cache", cache.toString())
        served = shipment.resolve("openapi.json").readBytes()
        fetch =
            { uri: URI ->
                fetched++
                if (uri.toString() == url) servedBytes() else error("404")
            }

        listOf(
            "openapi-v1.json",
            "asyncapi.json",
            "schema.sql",
        ).forEach { shipment.resolve(it).copyTo(work.resolve(it)) }

        contract = work.resolve("shipment.rialto.yaml")
        contract.writeText(
            shipment
                .resolve(
                    "shipment.rialto.yaml",
                ).readText()
                .replace("path: openapi.json", "path: \"$url\""),
        )
    }

    @AfterEach
    fun tearDown() {
        System.clearProperty("rialto.cache")
        work.toFile().setWritable(true)
    }

    @Test
    fun `fetches a new remote source, locks it and reads it offline from the cache (K4_1, K4_3)`() {
        // expect
        assertThat(codes()).isEmpty()
        assertThat(lock()).contains("\"$url\": \"${sha256(servedBytes())}\"")

        // given
        served = null

        // expect
        assertThat(codes(RemoteMode.OFFLINE)).isEmpty()
        assertThat(codes()).isEmpty()
    }

    @Test
    fun `reads JSON that YAML does not, from a URL that does not say it serves JSON`() {
        // given: tabs before the keys
        val bare = "https://api.example.com/v3/api-docs"
        val tabbed = servedBytes().decodeToString().replace("  ", "\t").encodeToByteArray()
        contract.writeText(contract.readText().replace(url, bare))
        fetch = { tabbed }

        // expect
        assertThat(codes()).isEmpty()
        assertThat(codes(RemoteMode.OFFLINE)).isEmpty()
    }

    @Test
    fun `rejects a changed source until it is updated on purpose (K4_2)`() {
        // given
        codes()
        val before = lock()
        cache.toFile().deleteRecursively()
        served = servedBytes() + " ".toByteArray()

        // expect
        assertThat(codes()).containsExactly("RIALTO-S004")
        assertThat(lock()).isEqualTo(before)

        // when
        val update = RemoteSources.update(contract, access)

        // then
        assertThat(update.diagnostics).isEmpty()
        assertThat(update.valueOrFail()).singleElement().matches { it.url == url && it.after == sha256(servedBytes()) }
        assertThat(codes()).isEmpty()
    }

    @Test
    fun `rejects a source that is neither cached nor fetchable, and plain http (K4_3, K4_4)`() {
        // expect
        assertThat(codes(RemoteMode.OFFLINE)).containsExactly("RIALTO-S003")

        // given
        served = null

        // expect
        assertThat(codes()).containsExactly("RIALTO-S003")

        // given
        contract.writeText(contract.readText().replace(url, url.replace("https://", "http://")))

        // expect
        assertThat(codes()).containsExactly("RIALTO-S005")
    }

    @Test
    fun `keeps a contract with only local sources free of a lock file`() {
        // given
        val local = shipment.resolve("shipment.rialto.yaml")

        // expect
        assertThat(ContractValidator.validate(local, access = access)).isInstanceOf(Outcome.Ok::class.java)
        assertThat(RialtoLock.of(local).file.toFile()).doesNotExist()
    }

    @Test
    fun `a contract is pinned when its lock has exactly its remote sources`() {
        // expect
        assertThat(RemoteSources.isPinned(contract)).isFalse()

        // when
        codes()

        // then
        assertThat(RemoteSources.isPinned(contract)).isTrue()

        // given: an entry the contract does not use, which the next run drops
        lockFile.writeText(lock() + "  \"https://x.example/old.json\": \"$otherVersion\"\n")

        // expect
        assertThat(RemoteSources.isPinned(contract)).isFalse()

        // given
        lockFile.writeText("- no lock\n")

        // expect
        assertThat(RemoteSources.isPinned(contract)).isFalse()
        assertThat(RemoteSources.isPinned(work.resolve("missing.yaml"))).isFalse()

        // given: a path that is no text is no remote source, and a finding of the run
        val unread = work.resolve("unread.yaml").apply { writeText("sources: {api: {path: 1}}\n") }

        // expect
        assertThat(RemoteSources.isPinned(unread)).isTrue()
    }

    @Test
    fun `offline, a locked source that is not cached is RIALTO-S003`() {
        // given
        codes()
        cache.resolve("sha256").toFile().deleteRecursively()

        // when
        val diagnostic =
            ContractValidator
                .validate(
                    contract,
                    RemoteMode.OFFLINE,
                ).diagnostics
                .single()

        // then
        assertThat(diagnostic.code).isEqualTo(Code.REMOTE_UNAVAILABLE)
        assertThat(diagnostic.message).isEqualTo("$url is not cached")
        assertThat(diagnostic.hint).isEqualTo("Build once without offline mode")
    }

    @Test
    fun `a fetched source the cache cannot store is RIALTO-S003, with a hint at the cache`() {
        // given
        val notADirectory = work.resolve("cache-file").also { it.writeText("") }
        System.setProperty("rialto.cache", notADirectory.toString())

        // when
        val diagnostic = ContractValidator.validate(contract, access = access).diagnostics.single()

        // then
        assertThat(diagnostic.code).isEqualTo(Code.REMOTE_UNAVAILABLE)
        assertThat(diagnostic.message).startsWith("Cannot store $url in the cache: ")
        assertThat(diagnostic.hint).contains("RIALTO_CACHE")
    }

    @Test
    fun `the scheme of a remote source may be in any case`() {
        // given
        contract.writeText(contract.readText().replace(url, url.replace("https://", "HTTPS://")))
        fetch = { servedBytes() }

        // expect
        assertThat(ContractValidator.validate(contract, access = access).diagnostics).isEmpty()
    }

    @Test
    fun `an interrupted fetch stops the run, and is no finding about the source`() {
        // given
        fetch = { throw InterruptedException("stop") }

        // expect
        assertThatThrownBy { ContractValidator.validate(contract, access = access) }
            .isInstanceOf(InterruptedException::class.java)
        assertThat(lockFile).doesNotExist()
    }

    @Test
    fun `a fetch that fails without a message names the exception`() {
        // given
        fetch = { throw java.io.IOException() }

        // when
        val diagnostic = ContractValidator.validate(contract, access = access).diagnostics.single()

        // then
        assertThat(diagnostic.code).isEqualTo(Code.REMOTE_UNAVAILABLE)
        assertThat(diagnostic.message).isEqualTo("Cannot fetch $url: java.io.IOException")
    }

    @Test
    fun `drops the entries of sources the contract no longer uses, and reads a cached source without fetching`() {
        // given
        codes()
        val hash = sha256(servedBytes())
        lockFile.writeText(
            OWNER + "sources:\n  \"$url\": \"$hash\"\n  \"https://old.example/a.json\": \"$hash\"\n",
        )
        fetched = 0

        // expect
        assertThat(codes()).isEmpty()
        assertThat(fetched).isZero()
        assertThat(lock()).isEqualTo(RialtoLock.text(CONTRACT, RialtoLock.Content(mapOf(url to hash))))
    }

    @Test
    fun `an update with errors locks nothing, and one of an unreadable contract is RIALTO-K001`() {
        // given
        served = null

        // when
        val unavailable = RemoteSources.update(contract, access)

        // then
        assertThat(unavailable).isInstanceOf(Outcome.Nok::class.java)
        assertThat(unavailable.diagnostics.map { it.id }).containsExactly("RIALTO-S003")
        assertThat(lockFile.toFile()).doesNotExist()

        // given
        contract.writeText("- a list\n")

        // when
        val unreadable = RemoteSources.update(contract, access)

        // then
        assertThat(unreadable).isInstanceOf(Outcome.Nok::class.java)
        assertThat(unreadable.diagnostics.single().code).isEqualTo(Code.UNREADABLE)
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "sources is a list                | sources: []                                             | RIALTO-K002",
            "sources is null                  | sources: ~                                              | RIALTO-K002",
            "a source without a path          | sources: {api: {kind: openapi}}                         | RIALTO-K002",
            "a contract of a later version    | sources: {}                                             | RIALTO-K003",
        ],
    )
    fun `an update of sources that cannot be read leaves the lock as it is`(
        case: String,
        sources: String,
        code: String,
    ) {
        // given
        codes()
        val before = lock()
        val version = if (code == "RIALTO-K003") "9.0.0" else "1.0.0"
        contract.writeText("rialto: '$version'\ninfo: {name: shipment, version: 1.0.0}\n$sources\n")

        // when
        val update = RemoteSources.update(contract, access)

        // then
        assertThat(update).describedAs(case).isInstanceOf(Outcome.Nok::class.java)
        assertThat(update.diagnostics.map { it.id }.distinct()).containsExactly(code)
        assertThat(lock()).isEqualTo(before)
    }

    @Test
    fun `an update of a contract with errors outside its sources pins them`() {
        // given
        contract.writeText(
            "rialto: '1.0.0'\ntypes: []\n" +
                "sources: {api: {kind: openapi, path: '$url', version: 1.0.0, status: current}}\n",
        )

        // when
        val update = RemoteSources.update(contract, access)

        // then
        assertThat(update.valueOrFail().map { it.url }).containsExactly(url)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unreadableLocks")
    fun `a lock that cannot be read is RIALTO-K010 on the contract, never taken as empty, with the other findings still reported`(
        text: String,
        reason: String,
    ) {
        // given
        val lock = lockFile
        lock.writeText(text)
        contract.writeText(contract.readText().replace("type: ShipmentId", "type: Missing"))
        fetched = 0

        // when
        val diagnostics = ContractValidator.validate(contract, access = access).diagnostics
        val error = diagnostics.single { it.code == Code.LOCK_UNUSABLE }

        // then
        assertThat(diagnostics.map { it.id }.distinct()).containsExactlyInAnyOrder("RIALTO-K010", "RIALTO-K004")
        assertThat(error.message)
            .startsWith("Cannot read the lock $lock: $reason")
            .endsWith(". Not pinned: $url")
        assertThat(error.location).isEqualTo(Location(contract))
        assertThat(error.hint).isEqualTo(hint)
        assertThat(error.requirement).isEqualTo("K4.5")
        assertThat(fetched).isZero()
        assertThat(lock.readText()).isEqualTo(text)
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = ["", "# nothing yet\n", "sources:\n"])
    fun `an empty lock, one with only a comment and one without sources are valid`(text: String) {
        // given
        lockFile.writeText(text)

        // expect
        assertThat(codes()).isEmpty()
    }

    @Test
    fun `a lock with keys of a newer version is RIALTO-K010 when a source must be pinned, and stays as it is`() {
        // given
        val text = "generators: {fabrio: \"1.0.0\"}\n"
        lockFile.writeText(text)

        // when
        val error = ContractValidator.validate(contract, access = access).diagnostics.single()

        // then
        assertThat(error.code).isEqualTo(Code.LOCK_UNUSABLE)
        assertThat(error.message).contains("it was written by a newer Rialto, which also locks generators")
        assertThat(error.hint).startsWith("Run a version of Rialto")
        assertThat(lockFile.readText()).isEqualTo(text)
    }

    @Test
    fun `a directory named rialto lock is RIALTO-K010, also for an update`() {
        // given
        val lock = lockFile
        java.nio.file.Files
            .createDirectory(lock)

        // when
        val diagnostic = ContractValidator.validate(contract, access = access).diagnostics.single()

        // then
        assertThat(diagnostic.code).isEqualTo(Code.LOCK_UNUSABLE)
        assertThat(diagnostic.message).isEqualTo("Cannot read the lock $lock: it is a directory. Not pinned: $url")
        assertThat(fetched).isZero()

        // when
        val update = RemoteSources.update(contract, access)

        // then
        assertThat(update).isInstanceOf(Outcome.Nok::class.java)
        assertThat(update.diagnostics.single().message).isEqualTo(diagnostic.message)
        assertThat(lock.toFile()).isDirectory()
    }

    @Test
    fun `an unreadable lock next to a contract without remote sources names no sources`() {
        // given
        val local = work.resolve("local.rialto.yaml")
        local.writeText("rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\n")
        val lock = RialtoLock.of(local).file
        lock.writeText("- a\n")

        // when: without remote sources nothing is fetched, so the default access is never used
        val diagnostic = ContractValidator.validate(local).diagnostics.single()

        // then
        assertThat(
            RemoteSources
                .update(local)
                .diagnostics
                .single()
                .message,
        ).isEqualTo(diagnostic.message)
        assertThat(diagnostic.message).isEqualTo("Cannot read the lock $lock: not a mapping")
        assertThat(diagnostic.location).isEqualTo(Location(local))
    }

    @Test
    fun `a lock that cannot be read for lack of permission gives the reason of the system`() {
        // given
        val lock = lockFile
        lock.writeText("sources: {}\n")
        org.junit.jupiter.api.Assumptions
            .assumeTrue(lock.toFile().setReadable(false))
        org.junit.jupiter.api.Assumptions
            .assumeFalse(
                java.nio.file.Files
                    .isReadable(lock),
            )
        try {
            // when
            val diagnostic = ContractValidator.validate(contract, access = access).diagnostics.single()

            // then
            assertThat(diagnostic.message)
                .isEqualTo("Cannot read the lock $lock: Permission denied. Not pinned: $url")
        } finally {
            lock.toFile().setReadable(true)
        }
    }

    @Test
    fun `a lock that must change but cannot be written is RIALTO-K010, naming the sources it could not pin`() {
        // given
        org.junit.jupiter.api.Assumptions
            .assumeTrue(work.toFile().setWritable(false))
        org.junit.jupiter.api.Assumptions
            .assumeFalse(
                java.nio.file.Files
                    .isWritable(work),
            )
        val lock = lockFile

        // when
        val diagnostic = ContractValidator.validate(contract, access = access).diagnostics.single()

        // then
        assertThat(diagnostic.code).isEqualTo(Code.LOCK_UNUSABLE)
        assertThat(diagnostic.message)
            .isEqualTo("Cannot write the lock $lock: Permission denied. Not pinned: $url")
        assertThat(diagnostic.location).isEqualTo(Location(contract))
        assertThat(diagnostic.hint).isEqualTo(hint)

        // when
        val update = RemoteSources.update(contract, access)

        // then
        assertThat(update).isInstanceOf(Outcome.Nok::class.java)
        assertThat(update.diagnostics.single().code).isEqualTo(Code.LOCK_UNUSABLE)
    }

    @Test
    fun `a source another run pinned while this run ran stays in the lock`() {
        // given
        val other = "https://example.com/other.json"
        fetch = { uri ->
            anotherRunPins(other to otherVersion)
            if (uri.toString() == url) servedBytes() else error("404")
        }

        // expect
        assertThat(codes()).isEmpty()
        assertThat(RialtoLock.of(contract).read().sources)
            .containsExactlyInAnyOrderEntriesOf(mapOf(url to sha256(servedBytes()), other to otherVersion))
    }

    @Test
    fun `a source another run pinned to another hash while this run ran is a conflict, not overwritten`() {
        // given
        fetch = { uri ->
            anotherRunPins(url to otherVersion)
            if (uri.toString() == url) servedBytes() else error("404")
        }

        // when
        val diagnostics = ContractValidator.validate(contract, RemoteMode.LOCKED, access).diagnostics

        // then
        val error = diagnostics.single { it.code == Code.LOCK_UNUSABLE }
        assertThat(error.message).contains("Another run changed the lock").endsWith("Not pinned: $url")
        assertThat(error.hint).isEqualTo("Run again to pin the sources against the lock as it is now")
        assertThat(
            RialtoLock.of(contract).read().sources,
        ).isEqualTo(mapOf(url to otherVersion))
    }

    @Test
    fun `a lock another run holds too long leaves the new source unpinned, with a hint to wait`() {
        // given
        val real = work.toRealPath().resolve("shipment.rialto.lock")
        val lockFile =
            cache.resolve("locks").createDirectories().resolve(sha256(real.toString().toByteArray()) + ".lck")
        lockTimeout = Duration.ofMillis(100)

        // when
        val diagnostics =
            FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
                channel.lock().use {
                    CompletableFuture
                        .supplyAsync { ContractValidator.validate(contract, RemoteMode.LOCKED, access).diagnostics }
                        .join()
                }
            }

        // then
        val error = diagnostics.single { it.code == Code.LOCK_UNUSABLE }
        assertThat(error.message).contains("another run held it for more than 0 s").endsWith("Not pinned: $url")
        assertThat(error.hint).isEqualTo("Wait for the other run to finish, or stop it, then run again")
    }

    @Test
    fun `contracts in one directory each keep their own lock, so a build of one never unpins the other (K4_6)`() {
        // given
        val other = "https://pay.example.com/openapi.json"
        // other bytes than the API of shipment, so the two never share a cached copy
        val payments = shipment.resolve("openapi.json").readBytes() + "\n".toByteArray()
        fetch = { uri ->
            fetched++
            when (uri.toString()) {
                url -> servedBytes()
                other -> payments
                else -> error("404")
            }
        }

        val billing = work.resolve("billing.rialto.yaml")
        billing.writeText(contract.readText().replace(url, other))
        assertThat(ContractValidator.validate(billing, access = access).diagnostics).isEmpty()
        val billingLock = RialtoLock.of(billing).file.readText()

        // when
        assertThat(codes()).isEmpty()

        // then
        assertThat(RialtoLock.of(billing).file.readText()).isEqualTo(billingLock)
        assertThat(RialtoLock.of(billing).read().sources).containsOnlyKeys(other)
        assertThat(RialtoLock.of(contract).read().sources).containsOnlyKeys(url)
        assertThat(billingLock).startsWith(RialtoLock.text("billing.rialto.yaml", RialtoLock.Content()).lines()[0])
        assertThat(billingLock).contains("contract: \"billing.rialto.yaml\"")

        // given: the API of billing changes upstream
        val changed = payments + " ".toByteArray()
        cache.resolve("sha256").toFile().deleteRecursively()
        fetch = { uri -> if (uri.toString() == other) changed else servedBytes() }

        // expect: a build of the other contract leaves it alone, and billing still sees the change
        assertThat(codes()).isEmpty()
        assertThat(ContractValidator.validate(billing, access = access).diagnostics.map { it.id })
            .containsExactly("RIALTO-S004")
    }

    @Test
    fun `two roots that share a lock name are told apart by the contract the lock names (K4_7)`() {
        // given
        codes()
        val twin = work.resolve("shipment.yaml")
        twin.writeText(contract.readText())
        val before = lock()
        fetched = 0

        // when
        val diagnostic = ContractValidator.validate(twin, access = access).diagnostics.single()

        // then
        assertThat(RialtoLock.of(twin).file).isEqualTo(lockFile)
        assertThat(diagnostic.code).isEqualTo(Code.LOCK_UNUSABLE)
        assertThat(diagnostic.message)
            .isEqualTo("Cannot read the lock $lockFile: it belongs to $CONTRACT. Not pinned: $url")
        assertThat(diagnostic.hint).isEqualTo("Repair or remove shipment.rialto.lock, then run `rialto sources update`")
        assertThat(fetched).isZero()
        assertThat(lock()).isEqualTo(before)
    }

    @Test
    fun `a lock that only drops unused entries and cannot be written is left as it is`() {
        // given
        codes()
        val hash = sha256(servedBytes())
        val text = OWNER + "sources:\n  \"$url\": \"$hash\"\n  \"https://old.example/a.json\": \"$hash\"\n"
        lockFile.writeText(text)
        org.junit.jupiter.api.Assumptions
            .assumeTrue(work.toFile().setWritable(false))
        org.junit.jupiter.api.Assumptions
            .assumeFalse(
                java.nio.file.Files
                    .isWritable(work),
            )

        // expect
        assertThat(codes()).isEmpty()
        assertThat(lock()).isEqualTo(text)
    }

    @Test
    fun `a URL that two sources share is fetched once, and pinned once`() {
        // given
        val second = "  copy: {kind: openapi, path: \"$url\", version: 2.0.0, status: current}\n"
        contract.writeText(contract.readText().replace("sources:\n", "sources:\n$second"))

        // expect
        assertThat(codes()).isEmpty()
        assertThat(fetched).isEqualTo(1)
        assertThat(lock()).containsOnlyOnce(url)
    }

    @Test
    fun `a run with an error outside the sources writes nothing to the lock`() {
        // given
        contract.writeText(contract.readText().replace("type: ShipmentId", "type: Missing"))

        // expect
        assertThat(codes()).containsOnly("RIALTO-K004")
        assertThat(lockFile.toFile()).doesNotExist()
    }

    @Test
    fun `the cache lies in the system property, else the environment, else the home directory`() {
        // expect
        assertThat(RialtoCache.dir()).isEqualTo(cache)

        // given
        System.clearProperty("rialto.cache")
        val expected =
            System.getenv("RIALTO_CACHE")
                ?: Path.of(System.getProperty("user.home"), ".cache", "rialto").toString()

        // expect
        assertThat(RialtoCache.dir()).isEqualTo(Path.of(expected))
    }

    @Test
    fun `a locked source that left the cache is fetched again and read when it still has its hash`() {
        // given
        codes()
        val before = lock()
        cache.resolve("sha256").toFile().deleteRecursively()

        // expect
        assertThat(codes()).isEmpty()
        assertThat(fetched).isEqualTo(2)
        assertThat(lock()).isEqualTo(before)
    }

    @Test
    fun `offline, a lock with an entry the contract no longer uses is left as it is`() {
        // given
        codes()
        val text =
            lock() + "  \"https://old.example/a.json\": \"${sha256(servedBytes())}\"\n"
        lockFile.writeText(text)

        // expect
        assertThat(codes(RemoteMode.OFFLINE)).isEmpty()
        assertThat(lock()).isEqualTo(text)
    }

    @Test
    fun `a change is reported as url, before and after, and an update by its count`() {
        // expect
        assertThat(RemoteChange("https://a", null, "2").toString()).isEqualTo("https://a: new -> 2")
        assertThat(RemoteChange("https://a", "1", "2").toString()).isEqualTo("https://a: 1 -> 2")
        assertThat(RemoteChange.summary(listOf(RemoteChange("https://a", "1", "2")), contract))
            .isEqualTo("1 remote source(s) updated in shipment.rialto.lock")
    }

    private fun codes(remote: RemoteMode = RemoteMode.LOCKED) =
        ContractValidator.validate(contract, remote, access).diagnostics.map { it.code.id }

    private fun lock() = lockFile.readText()

    private fun anotherRunPins(source: Pair<String, String>) {
        RialtoLock.of(contract).update { it.copy(sources = it.sources + source) }
    }

    private companion object {
        const val URL = "https://api.example.com/shipments/openapi.json"

        /** The root of the contract of these tests, and the line by which its lock names it (K4.7). */
        const val CONTRACT = "shipment.rialto.yaml"
        const val OWNER = "contract: \"$CONTRACT\"\n"

        @JvmStatic
        fun unreadableLocks() =
            listOf(
                Arguments.of("- not a mapping\n", "not a mapping"),
                Arguments.of("sources: [a]\n", "sources is not a mapping"),
                Arguments.of("sources:\n  \"$URL\": [a]\n", "the hash of $URL is not a SHA-256 in lower-case hex"),
                Arguments.of("sources: [\n", "not valid YAML: "),
                Arguments.of(
                    "contract: shipment.rialto.yaml\nsources:\n  \"$URL\": \"${"0".repeat(64)}\"\n" +
                        "  \"$URL\": \"${"1".repeat(64)}\"\n",
                    "not valid YAML: Duplicate Object property \"$URL\"",
                ),
                Arguments.of("sources:\n  \"$URL\": \"${"0".repeat(64)}\"\n", "it names no contract"),
                Arguments.of(
                    "contract: other.rialto.yaml\nsources:\n  \"$URL\": \"${"0".repeat(64)}\"\n",
                    "it belongs to other.rialto.yaml",
                ),
            )
    }
}
