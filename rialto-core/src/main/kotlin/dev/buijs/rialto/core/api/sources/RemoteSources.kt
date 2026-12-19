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

package dev.buijs.rialto.core.api.sources

import dev.buijs.rialto.core.api.diagnostics.Location
import dev.buijs.rialto.core.api.diagnostics.Outcome
import dev.buijs.rialto.core.api.document.LocatedDocument
import dev.buijs.rialto.core.api.lock.RialtoLock
import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.document.textOrNull
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.sources.remote.RemoteSession
import dev.buijs.rialto.core.sources.remote.RialtoCache
import dev.buijs.rialto.core.utilities.FileLocks
import dev.buijs.rialto.core.utilities.JsonPointer
import dev.buijs.rialto.core.utilities.httpFetch
import java.net.URI
import java.nio.file.Path
import java.time.Duration

/**
 * How a run reads remote sources (K4).
 *
 * Each mode is a policy: whether a pinned source is read from the cache, whether the network is used, whether a hash
 * other than the pin is an error, and whether the lock is written.
 */
public enum class RemoteMode(
    /** Whether a pinned source is read from the cache when it is there. */
    internal val readsCache: Boolean,
    /** Whether a source that is not read from the cache is fetched; if not, it is `RIALTO-S003`. */
    internal val fetches: Boolean,
    /** Whether a fetched source whose hash differs from its pin is rejected (`RIALTO-S004`). */
    internal val enforcesPins: Boolean,
    /** Whether the lock is written at the end of a run without errors. */
    internal val writesLock: Boolean,
) {
    /** Pinned sources come from the cache, or are fetched and checked; new sources are fetched and pinned. */
    LOCKED(readsCache = true, fetches = true, enforcesPins = true, writesLock = true),

    /** Only the cache is read; a source that is not pinned, or not cached, is rejected. */
    OFFLINE(readsCache = true, fetches = false, enforcesPins = true, writesLock = false),

    /** Every remote source is fetched again and pinned with its current hash. */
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
        /** Returns the last line of an update without errors of the contract whose root is [root]. */
        public fun summary(
            changes: List<RemoteChange>,
            root: Path,
        ): String = "${changes.size} remote source(s) updated in ${RialtoLock.of(root).file.fileName}"
    }
}

/**
 * Remote sources (K4): documents at an `https` URL, pinned by SHA-256 in the lock of the contract.
 *
 * The lock ([RialtoLock]) lies next to the root of the contract; the documents are kept by content in the
 * [RialtoCache]. A contract may build on an API another team publishes. Pinning its hash makes every build read exactly
 * the version that was reviewed and committed: a change upstream fails the build (`RIALTO-S004`) until someone accepts
 * it with [update], and a build without network can still run from the cache.
 */
public object RemoteSources {
    /**
     * Checks whether a source path is a URL rather than a local file.
     *
     * Any `://` counts, so a URL that is not `https` is taken as remote and rejected later (`RIALTO-S005`).
     */
    public fun isRemote(path: String): Boolean = "://" in path

    /**
     * Fetches every remote source of [contractFile] again and pins its current hash; returns what changed.
     *
     * This is `rialto sources update` and `rialtoSourcesUpdate`: the deliberate step that accepts a new upstream
     * version. It is [Outcome.Nok] when the contract cannot be read, a source cannot be fetched or does not use
     * `https`, or the lock cannot be read, or cannot be written while a hash changes; then the lock is left as it was.
     */
    public fun update(
        contractFile: Path,
        access: RemoteAccess = RemoteAccess(),
    ): Outcome<List<RemoteChange>> = pin(contractFile, RemoteMode.UPDATE, access)

    /**
     * Reads every remote source of [contractFile] in [mode] and writes the lock as a run does; returns what changed.
     *
     * Unlike a validation, it checks nothing else of the contract, so it suits a contract that is not valid on its
     * own, such as the base of an export, whose pins the exported contract takes over. In [RemoteMode.LOCKED] a source
     * the lock does not pin yet is fetched and pinned, and a pin that is there is kept and checked. It is
     * [Outcome.Nok] as [update] is, and in [RemoteMode.OFFLINE] also for a source that is not pinned or not cached.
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

        val diagnostics = Diagnostics()
        val session = RemoteSession(contractFile, mode, diagnostics, access)
        remoteSourcesOf(document).forEach { (url, location) -> session.resolve(url, location) }
        return Outcome.of(session.finish(), diagnostics.all)
    }

    /**
     * Checks whether the lock of [contractFile] pins exactly its remote sources, so a run has no reason to write it.
     *
     * This is for a build tool that may take a result from a cache instead of running. Only the set of URLs is
     * compared, not whether the hashes still match upstream. It is false when the contract or its lock cannot be
     * read, which a run reports.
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
 * How a run reaches its remote sources; tests replace [fetch] to run without network.
 *
 * @property fetch reads the body of a URL; throws on a failure or a status other than 200
 * @property lockTimeout how long a run waits for another run that is changing the lock of the contract
 */
public data class RemoteAccess(
    val fetch: (URI) -> ByteArray = ::httpFetch,
    val lockTimeout: Duration = FileLocks.TIMEOUT,
)
