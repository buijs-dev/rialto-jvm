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

import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Location
import dev.buijs.rialto.core.lock.api.RialtoLock
import dev.buijs.rialto.core.sources.api.RemoteAccess
import dev.buijs.rialto.core.sources.api.RemoteChange
import dev.buijs.rialto.core.sources.api.RemoteMode
import dev.buijs.rialto.core.sources.api.RemoteSources
import dev.buijs.rialto.core.utilities.FileLocks
import dev.buijs.rialto.core.utilities.sha256
import dev.buijs.rialto.io.api.osMessage
import java.io.IOException
import java.net.URI
import java.nio.file.Path

/**
 * One run over the remote sources of a contract, from reading the lock to writing it.
 *
 * **Order of calls.** The caller calls [resolve] for each remote source, and [finish] once at the end. The lock is
 * written at most once per run, and only when the run had no errors. A failed run therefore never pins a state that was
 * only partly checked.
 *
 * **Shared URLs.** A URL that several sources share is resolved once. Those sources read the same document, and the
 * lock pins one hash for it.
 *
 * **Findings.** A session belongs to the step that creates it, which is [RemoteSources.pin] or
 * [Sources.open][dev.buijs.rialto.core.sources.api.Sources.Companion.open]. It reports into the [diagnostics] of that
 * step, so its findings appear in the order of the sources.
 *
 * **Failed runs.** By default, [finish] treats any error in [diagnostics] as a failed run, even when it is not about a
 * remote source. A caller can also pass `failed` itself, as a validation does after its checks.
 */
internal class RemoteSession(
    private val contractFile: Path,
    private val mode: RemoteMode,
    private val diagnostics: Diagnostics,
    private val access: RemoteAccess,
) {
    private val rialtoLock = RialtoLock.of(contractFile, access.lockTimeout)
    private val lockFile = rialtoLock.file
    private val lockName = lockFile.fileName.toString()

    /** The lock as it was at the start of this run. */
    private val lock: LockState = readLock()

    /** The hash this run pins for each URL it resolved. This becomes the next content of the lock. */
    private val accepted = linkedMapOf<String, String>()

    /** The URLs that stay unpinned because the lock cannot be read. */
    private val unpinned = linkedSetOf<String>()

    /** Whether the unreadable lock was already reported, which happens once per run. */
    private var reported = false

    /** The result for each URL so far. A second source with the same URL is not fetched or reported again. */
    private val resolved = mutableMapOf<String, Path?>()

    /**
     * Returns the cached copy of [url], or null when the document is not available.
     *
     * The document is fetched when needed and when the mode allows it. A failure is reported at [location]. A later
     * call with the same URL returns the same result and reports nothing.
     *
     * When the lock cannot be read, the result is null and nothing is reported here. [checkLock] reports the URL later.
     *
     * @throws InterruptedException when the thread is interrupted while it waits for the document
     */
    fun resolve(
        url: String,
        location: Location,
    ): Path? =
        if (url in resolved) {
            resolved[url]
        } else {
            resolveOnce(url, location).also { resolved[url] = it }
        }

    /**
     * Writes the lock unless the run [failed], and returns the sources whose pinned hash changed.
     *
     * **Content.** The new lock holds exactly the sources that this run resolved. It is therefore also written when the
     * contract only dropped a source. A mode that does not write the lock leaves it as it is.
     *
     * **No changes returned.** The result is empty when the run failed, or when the lock could not be read or written
     * as described below.
     *
     * **Unreadable lock.** [checkLock] reports it (`RIALTO-K010`).
     *
     * **Conflicts and write errors.** A conflict with another run is reported as `RIALTO-K010`. So is a failed write of
     * a new or changed hash. A failed write that would only drop sources is not reported, because the next run drops
     * them again.
     */
    fun finish(failed: Boolean = diagnostics.hasErrors): List<RemoteChange> {
        val pins =
            when (lock) {
                is LockState.Unreadable -> return checkLock()
                is LockState.Readable -> lock.pins
            }

        // A failed run never pins a state that was only partly checked.
        if (failed) {
            return emptyList()
        }

        val changes = changesSince(pins)

        // The new lock holds exactly the sources of this run: an entry the contract no longer uses is dropped.
        if (!mode.writesLock || accepted == pins) {
            return changes
        }

        return when (val written = writeLock(base = pins, next = accepted)) {
            is WriteResult.Written -> changes
            is WriteResult.Conflict -> reportConflict(written.urls)
            // Dropping an entry that is no longer used can wait for the next run; a new or changed hash cannot.
            is WriteResult.Failed -> if (changes.isEmpty()) changes else reportWriteFailure(written.error, changes)
        }
    }

    /**
     * Reports a lock that cannot be read, with the sources that stay unpinned (`RIALTO-K010`).
     *
     * It is reported once per run. [Sources.open][dev.buijs.rialto.core.sources.api.Sources.Companion.open] calls this
     * function right after it resolves the sources. The finding then comes before those of the checks that miss these
     * sources.
     *
     * @return always an empty list, so that [finish] can return it as its result
     */
    fun checkLock(): List<RemoteChange> {
        if (lock is LockState.Unreadable && !reported) {
            reported = true
            lockError("Cannot read the lock $lockFile: ${lock.reason}", unpinned)
        }

        return emptyList()
    }

    // ---- resolve: the steps ----------------------------------------------------------------------------------

    private fun resolveOnce(
        url: String,
        location: Location,
    ): Path? {
        if (!url.startsWith("https://", ignoreCase = true)) {
            return rejectScheme(url, location)
        }

        val pins =
            when (lock) {
                // Reported once, by checkLock (RIALTO-K010); its sources are neither fetched nor pinned.
                is LockState.Unreadable -> {
                    unpinned += url
                    return null
                }
                is LockState.Readable -> {
                    lock.pins
                }
            }

        val source = Remote(url, pins[url], RialtoCache.nameOf(url), location)
        return fromCache(source) ?: download(source)
    }

    /**
     * Returns the cached copy of [source], or null when it cannot be used.
     *
     * It is only used when [source] is pinned, this mode reads the cache, and the copy is intact.
     */
    private fun fromCache(source: Remote): Path? {
        val pin = source.pin?.takeIf { mode.readsCache } ?: return null
        return RialtoCache.cached(pin, source.name)?.also { accepted[source.url] = pin }
    }

    /**
     * Fetches [source], checks it against its pin and stores it in the cache.
     *
     * Returns the cached file, or null after reporting one of these findings:
     * - `RIALTO-S003` when this mode does not fetch, the fetch fails, or the cache cannot be written
     * - `RIALTO-S004` when the hash differs from the pin, in a mode that enforces pins
     */
    private fun download(source: Remote): Path? {
        if (!mode.fetches) {
            return rejectOffline(source)
        }

        val body = fetchBody(source) ?: return null
        val hash = sha256(body)
        val pin = source.pin?.takeIf { mode.enforcesPins }
        if (pin != null && hash != pin) {
            return rejectChanged(source)
        }

        return try {
            RialtoCache.store(hash, source.name, body).also { accepted[source.url] = hash }
        } catch (e: IOException) {
            diagnostics.error(
                code = Code.REMOTE_UNAVAILABLE,
                message = "Cannot store ${source.url} in the cache: ${e.message}",
                location = source.location,
                hint = "Make the cache writable, or point rialto.cache or RIALTO_CACHE at another directory",
            )
            null
        }
    }

    /**
     * Returns the body of [source], or null after reporting that it cannot be fetched (`RIALTO-S003`).
     *
     * @throws InterruptedException when the thread is interrupted while it waits
     */
    private fun fetchBody(source: Remote): ByteArray? =
        try {
            access.fetch(URI.create(source.url))
        } catch (e: InterruptedException) {
            // The run has to stop. That says nothing about the source.
            throw e
        } catch (e: Exception) {
            diagnostics.error(
                code = Code.REMOTE_UNAVAILABLE,
                message = "Cannot fetch ${source.url}: ${e.message ?: e}",
                location = source.location,
            )
            null
        }

    private fun rejectScheme(
        url: String,
        location: Location,
    ): Path? {
        diagnostics.error(
            code = Code.REMOTE_SCHEME,
            message = "Remote source $url does not use https",
            location = location,
        )
        return null
    }

    private fun rejectOffline(source: Remote): Path? {
        diagnostics.error(
            code = Code.REMOTE_UNAVAILABLE,
            message =
                if (source.pin == null) {
                    "${source.url} is not in $lockName and cannot be fetched offline"
                } else {
                    "${source.url} is not cached"
                },
            location = source.location,
            hint = "Build once without offline mode",
        )
        return null
    }

    private fun rejectChanged(source: Remote): Path? {
        diagnostics.error(
            code = Code.REMOTE_CHANGED,
            message = "${source.url} changed since it was locked in $lockName",
            location = source.location,
            hint = "Run `rialto sources update` (or rialtoSourcesUpdate) to accept the new version",
        )
        return null
    }

    // ---- finish: the steps -----------------------------------------------------------------------------------

    /**
     * Returns the sources that are new in this run or that have another hash than in [pins].
     *
     * @param pins the content of the lock at the start of this run
     */
    private fun changesSince(pins: Map<String, String>): List<RemoteChange> =
        accepted
            .filter { (url, hash) -> pins[url] != hash }
            .map { (url, hash) -> RemoteChange(url, pins[url], hash) }

    /**
     * Applies the changes of this run to the lock as it is now, and writes it.
     *
     * Another run may have written the lock since this run read it. It is a conflict when this run pins a new hash for
     * a source that the other run changed in another way. Nothing is then written.
     *
     * @param base the sources in the lock at the start of this run
     * @param next the sources that this run pins
     * @return the outcome, where an [IOException] on reading or writing the lock becomes [WriteResult.Failed]
     */
    private fun writeLock(
        base: Map<String, String>,
        next: Map<String, String>,
    ): WriteResult =
        try {
            when (val merged = rialtoLock.merge(base = base, next = next)) {
                RialtoLock.Merge.Merged -> WriteResult.Written
                is RialtoLock.Merge.Conflict -> WriteResult.Conflict(merged.urls)
            }
        } catch (e: IOException) {
            WriteResult.Failed(e)
        }

    private fun reportConflict(urls: Set<String>): List<RemoteChange> {
        lockError(
            "Another run changed the lock $lockFile while this run pinned the same sources",
            urls,
            hint = "Run again to pin the sources against the lock as it is now",
        )
        return emptyList()
    }

    private fun reportWriteFailure(
        error: IOException,
        changes: List<RemoteChange>,
    ): List<RemoteChange> {
        val hint =
            when (error) {
                is FileLocks.Timeout -> "Wait for the other run to finish, or stop it, then run again"
                is RialtoLock.NewerVersion -> "Run a version of Rialto that is at least the one that wrote $lockName"
                else -> repairLock(lockName)
            }

        lockError("Cannot write the lock $lockFile: ${osMessage(error)}", changes.map { it.url }, hint)
        return emptyList()
    }

    /** Reports `RIALTO-K010` at the contract file, with the sources that stay [unpinned] (K4.5). */
    private fun lockError(
        message: String,
        unpinned: Collection<String>,
        hint: String = repairLock(lockName),
    ) {
        val sources = if (unpinned.isEmpty()) "" else ". Not pinned: ${unpinned.joinToString(", ")}"
        diagnostics.error(Code.LOCK_UNUSABLE, message + sources, Location(contractFile), hint)
    }

    private fun readLock(): LockState =
        try {
            LockState.Readable(rialtoLock.read().sources)
        } catch (e: RialtoLock.Unreadable) {
            LockState.Unreadable(e.reason)
        }

    /** The lock as a run read it. An unreadable lock is a separate case and is never treated as an empty one. */
    private sealed interface LockState {
        data class Readable(
            val pins: Map<String, String>,
        ) : LockState

        data class Unreadable(
            val reason: String,
        ) : LockState
    }

    /**
     * One remote source in a run.
     *
     * @property pin the hash in the lock, or null when the source is not pinned
     * @property name the file name in the cache
     * @property location the place in the contract where findings about this source are reported
     */
    private data class Remote(
        val url: String,
        val pin: String?,
        val name: String,
        val location: Location,
    )

    /** The result of [writeLock]. */
    private sealed interface WriteResult {
        data object Written : WriteResult

        data class Conflict(
            val urls: Set<String>,
        ) : WriteResult

        data class Failed(
            val error: IOException,
        ) : WriteResult
    }
}

/** Returns the hint for an unusable lock named [lockName]. */
private fun repairLock(lockName: String) = "Repair or remove $lockName, then run `rialto sources update`"
