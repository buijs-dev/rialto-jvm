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

import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.diagnostics.api.Location
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.document.textOrNull
import dev.buijs.rialto.core.lock.api.RialtoLock
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.schema.ContractSchema
import dev.buijs.rialto.core.sources.remote.RemoteSession
import dev.buijs.rialto.core.sources.remote.RialtoCache
import dev.buijs.rialto.core.utilities.FileLocks
import dev.buijs.rialto.core.utilities.JsonPointer
import dev.buijs.rialto.core.utilities.httpFetch
import java.net.URI
import java.nio.file.Path
import java.time.Duration

/**
 * The way a run reads remote sources (K4).
 *
 * Each mode makes a choice about the cache, the network, the pins and the lock.
 */
public enum class RemoteMode(
    /** Whether a pinned source is read from the cache when it is there. */
    internal val readsCache: Boolean,
    /** Whether a source that is not read from the cache is fetched. If not, it is rejected (`RIALTO-S003`). */
    internal val fetches: Boolean,
    /** Whether a fetched source whose hash differs from its pin is rejected (`RIALTO-S004`). */
    internal val enforcesPins: Boolean,
    /** Whether a run without errors writes the lock at its end. */
    internal val writesLock: Boolean,
) {
    /** Reads pinned sources from the cache, or fetches and checks them. New sources are fetched and pinned. */
    LOCKED(readsCache = true, fetches = true, enforcesPins = true, writesLock = true),

    /** Reads only the cache. A source that is not pinned or not cached is rejected. */
    OFFLINE(readsCache = true, fetches = false, enforcesPins = true, writesLock = false),

    /** Fetches every remote source again and pins its current hash. */
    UPDATE(readsCache = false, fetches = true, enforcesPins = false, writesLock = true),
}

/**
 * A remote source whose pinned hash a run changed.
 *
 * @property before the hash the lock held, or null for a source that was not pinned yet
 * @property after the hash the run pinned
 */
public data class RemoteChange(
    val url: String,
    val before: String?,
    val after: String,
) {
    /**
     * Returns the change as `rialto sources update` and `rialtoSourcesUpdate` report it.
     *
     * The form is `<url>: <before> -> <after>`, with `new` for a source that was not pinned before.
     */
    override fun toString(): String = "$url: ${before ?: "new"} -> $after"

    public companion object {
        /** Returns the last line that a successful update of the contract at [root] prints. */
        public fun summary(
            changes: List<RemoteChange>,
            root: Path,
        ): String = "${changes.size} remote source(s) updated in ${RialtoLock.of(root).file.fileName}"
    }
}

/**
 * The remote sources of a contract, which are documents at an `https` URL (K4).
 *
 * A contract may build on an API that another team publishes. The lock of the contract ([RialtoLock]) pins each
 * document by its SHA-256. Every build therefore reads exactly the version that was reviewed and committed.
 *
 * The [RialtoCache] keeps the documents by content, so a build can also run without network. When a build fetches a
 * document that differs from its pin, it fails (`RIALTO-S004`). It keeps failing until someone accepts the new version
 * with [update].
 */
public object RemoteSources {
    /**
     * Returns whether [path], the path of a source, is a URL rather than a local file.
     *
     * Any path with `://` counts as a URL. A URL that does not use `https` is rejected later (`RIALTO-S005`).
     */
    public fun isRemote(path: String): Boolean = "://" in path

    /**
     * Fetches every remote source of [contractFile] again and pins its current hash.
     *
     * This is `rialto sources update` and `rialtoSourcesUpdate`, the deliberate step that accepts a new upstream
     * version.
     *
     * The result is [Outcome.Nok] in the cases below, and the lock then stays as it was:
     * - The contract or its lock cannot be read.
     * - The contract has another format version, or its `sources` do not fit the JSON Schema.
     * - A source does not use `https`, cannot be fetched or cannot be stored in the cache.
     * - A hash changes but the lock cannot be written, or another run changed the same pin.
     *
     * @return the sources whose pinned hash changed
     * @throws InterruptedException when the thread is interrupted while it waits for a remote source or for the lock
     */
    public fun update(
        contractFile: Path,
        access: RemoteAccess = RemoteAccess(),
    ): Outcome<List<RemoteChange>> = pin(contractFile, RemoteMode.UPDATE, access)

    /**
     * Reads every remote source of [contractFile] in [mode], and writes the lock when the mode does so.
     *
     * Only the format version and the `sources` of the contract are checked. This suits a contract that is not valid on its own, such as the base of
     * an export. The exported contract takes over the pins of its base.
     *
     * In [RemoteMode.LOCKED], a source without a pin is fetched and pinned. An existing pin is kept and checked.
     *
     * The result is [Outcome.Nok] in the same cases as for [update], and also in these:
     * - In [RemoteMode.LOCKED], a fetched source differs from its pin (`RIALTO-S004`).
     * - In [RemoteMode.OFFLINE], a source is not pinned or not cached (`RIALTO-S003`).
     *
     * @return the sources whose pinned hash changed
     * @throws InterruptedException when the thread is interrupted while it waits for a remote source or for the lock
     */
    public fun pin(
        contractFile: Path,
        mode: RemoteMode,
        access: RemoteAccess,
    ): Outcome<List<RemoteChange>> {
        val document =
            when (val read = LocatedDocument.readMapping(contractFile)) {
                is Outcome.Nok -> return read
                is Outcome.Ok -> read.value
            }

        // Sources that cannot be read would count as removed, and their pins would leave the lock.
        val invalid = ContractSchema.checkSources(document)
        if (invalid.isNotEmpty()) {
            return Outcome.Nok(invalid)
        }

        val diagnostics = Diagnostics()
        val session = RemoteSession(contractFile, mode, diagnostics, access)
        remoteSourcesOf(document).forEach { (url, location) -> session.resolve(url, location) }
        return Outcome.of(session.finish(), diagnostics.all)
    }

    /**
     * Returns whether the lock of [contractFile] pins exactly its remote sources.
     *
     * If so, a run has no reason to write the lock. A build tool may then take a result from its own cache instead of
     * running.
     *
     * Only the URLs are compared, not whether the hashes still match upstream. The result is false when the contract or
     * its lock cannot be read, which a run reports.
     */
    public fun isPinned(contractFile: Path): Boolean {
        val document =
            when (val read = LocatedDocument.readMapping(contractFile)) {
                is Outcome.Nok -> return false
                is Outcome.Ok -> read.value
            }

        val pins =
            try {
                RialtoLock.of(contractFile).read().sources
            } catch (_: RialtoLock.Unreadable) {
                return false
            }

        return pins.keys == remoteSourcesOf(document).map { (url, _) -> url }.toSet()
    }

    /** Returns the URL of every remote source of [document], with the location of its `path`. */
    private fun remoteSourcesOf(document: LocatedDocument): List<Pair<String, Location>> =
        document.root
            .path(ContractKeys.SOURCES)
            .properties()
            .mapNotNull { (name, source) -> source.path(ContractKeys.PATH).textOrNull()?.let { name to it } }
            .filter { (_, path) -> isRemote(path) }
            .map { (name, url) ->
                url to document.locate("/${ContractKeys.SOURCES}/${JsonPointer.segment(name)}/${ContractKeys.PATH}")
            }
}

/**
 * The way a run reaches its remote sources.
 *
 * Tests replace [fetch] to run without network.
 *
 * @property fetch reads the body of a URL, and throws when that fails or when the status is not 200
 * @property lockTimeout how long a run waits for another run that is changing the lock of the contract
 */
public data class RemoteAccess(
    val fetch: (URI) -> ByteArray = ::httpFetch,
    val lockTimeout: Duration = FileLocks.TIMEOUT,
)
