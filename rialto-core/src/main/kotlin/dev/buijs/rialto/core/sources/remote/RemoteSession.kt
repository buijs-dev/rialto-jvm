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

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.diagnostics.Location
import dev.buijs.rialto.core.api.lock.RialtoLock
import dev.buijs.rialto.core.api.sources.RemoteAccess
import dev.buijs.rialto.core.api.sources.RemoteChange
import dev.buijs.rialto.core.api.sources.RemoteMode
import dev.buijs.rialto.core.api.sources.RemoteSources
import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.utilities.FileLocks
import dev.buijs.rialto.core.utilities.sha256
import dev.buijs.rialto.io.api.osMessage
import java.io.IOException
import java.net.URI
import java.nio.file.Path

/**
 * One run over the remote sources of a contract: reads the lock at the start and writes it in [finish].
 *
 * The caller calls [resolve] for each remote source and [finish] once at the end, so the lock is written at most once
 * per run, and only when the run had no errors: a failed run never pins a half-checked state. A URL that several
 * sources share is resolved once, so they read one document and the lock pins one hash for it.
 *
 * A session belongs to the step that creates it ([RemoteSources.pin] or [Sources.open]) and reports into that step's
 * collector, [diagnostics], so its findings stand between the others in the order of the sources. By default
 * [finish] treats any error in that collector as a failed run, not only those of the remote sources; a caller that
 * knows better passes `failed` itself, as a validation does after its checks.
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

    /** The lock as this run read it at the start. */
    private val lock: LockState = readLock()

    /** The hash this run pins for each remote source it resolved, by URL: the next content of the lock. */
    private val accepted = linkedMapOf<String, String>()

    /** The remote sources an unreadable lock leaves unpinned. */
    private val unpinned = linkedSetOf<String>()

    /** Whether the unreadable lock was reported already; it is reported once per run. */
    private var reported = false

    /** What this run resolved each URL to, so a second source with that URL is neither fetched nor reported again. */
    private val resolved = mutableMapOf<String, Path?>()

    /**
     * Returns the cached copy of [url], fetching it when needed, or null when it cannot be had.
     *
     * The first failure for a URL is reported at [location]; a later call with the same URL returns the same result
     * and reports nothing. Under an unreadable lock nothing is reported here: [checkLock] names the URL later.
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
     * The new lock holds exactly the sources this run resolved, so it is also written when an entry is only dropped,
     * but never in a mode that does not write it. A failed run returns no changes. An unreadable lock is reported
     * (`RIALTO-K010`, via [checkLock]) instead. A conflict with another run, or a write that fails while a hash is new
     * or changed, is reported as `RIALTO-K010` and returns no changes; a write that only drops entries may fail
     * silently, as the next run drops them again.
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
     * Reports a lock that cannot be read (`RIALTO-K010`), once per run, naming the sources it leaves unpinned.
     *
     * The caller calls it right after the sources are resolved, so the finding stands before those of the checks that
     * find those sources missing. It always returns no changes, so [finish] can return its result.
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
        if (!url.startsWith("https://")) {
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

    /** Returns the cached copy of a pinned [source] when this mode reads the cache and the copy is intact. */
    private fun fromCache(source: Remote): Path? {
        val pin = source.pin?.takeIf { mode.readsCache } ?: return null
        return RialtoCache.cached(pin, source.name)?.also { accepted[source.url] = pin }
    }

    /**
     * Fetches [source], checks it against its pin and stores it in the cache; returns the cached file, or null.
     *
     * A mode that does not fetch rejects it (`RIALTO-S003`); a hash other than the pin is `RIALTO-S004` only in a mode
     * that enforces pins, and a cache that cannot be written is `RIALTO-S003`.
     */
    private fun download(source: Remote): Path? {
        if (!mode.fetches) {
            return rejectOffline(source)
        }

        val body = fetchBody(source) ?: return null
        val hash = sha256(body)
        if (mode.enforcesPins && source.pin != null && hash != source.pin) {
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

    /** Returns the body of [source], or null when it cannot be fetched (`RIALTO-S003`). */
    private fun fetchBody(source: Remote): ByteArray? =
        try {
            access.fetch(URI.create(source.url))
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

    /** Returns the sources this run pins to another hash than [pins], the lock as this run read it. */
    private fun changesSince(pins: Map<String, String>): List<RemoteChange> =
        accepted
            .filter { (url, hash) -> pins[url] != hash }
            .map { (url, hash) -> RemoteChange(url, pins[url], hash) }

    /**
     * Writes the changes of this run, from [base] to [next], onto the lock as it is now.
     *
     * [base] is the lock as this run read it; another run may have written the lock since. Nothing is written on a
     * conflict, and an [IOException] while reading or writing the lock becomes [WriteResult.Failed].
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
            if (error is FileLocks.Timeout) {
                "Wait for the other run to finish, or stop it, then run again"
            } else {
                repairLock(lockName)
            }

        lockError("Cannot write the lock $lockFile: ${osMessage(error)}", changes.map { it.url }, hint)
        return emptyList()
    }

    /** Reports `RIALTO-K010` on the contract (K4.5), naming the lock and the sources it leaves unpinned. */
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

    /** The lock as a run read it; an unreadable lock is kept apart, never taken as an empty one. */
    private sealed interface LockState {
        data class Readable(
            val pins: Map<String, String>,
        ) : LockState

        data class Unreadable(
            val reason: String,
        ) : LockState
    }

    /** One remote source in a run: its [url], its [pin] in the lock (if any), its [name] in the cache, [location]. */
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
