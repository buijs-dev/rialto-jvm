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

import dev.buijs.rialto.core.api.lock.RialtoLock
import dev.buijs.rialto.core.utilities.sha256
import dev.buijs.rialto.io.api.writeAtomically
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readBytes

/**
 * The cache of Rialto tooling.
 *
 * It lies in the system property `rialto.cache`, else in the environment variable `RIALTO_CACHE`, each only when not
 * blank, else in `~/.cache/rialto`. It holds two things: the remote sources by content (`sha256/<hash>/<file name>`,
 * K4), so a pinned version can be read again without network; and the file locks under `locks`, through which runs
 * that work on the same contract take turns changing its lock ([RialtoLock]).
 */
internal object RialtoCache {
    /** Returns the root of the cache. */
    fun dir(): Path =
        dir(System.getProperty("rialto.cache"), System.getenv("RIALTO_CACHE"), System.getProperty("user.home"))

    /**
     * Returns the root of the cache: the system [property], else the [environment] variable, else under [home].
     *
     * An empty or blank value counts as not set, so a CI variable that is not set never makes the working directory
     * the cache.
     */
    internal fun dir(
        property: String?,
        environment: String?,
        home: String,
    ): Path =
        listOfNotNull(property, environment)
            .firstOrNull { it.isNotBlank() }
            ?.let { Path.of(it) }
            ?: Path.of(home, ".cache", "rialto")

    /** Returns the directory of the file locks. */
    internal fun locks(): Path = dir().resolve("locks")

    /**
     * Returns the cached document [name] with [hash], or null when it is missing, cannot be read or no longer has
     * [hash].
     *
     * A null makes the caller treat the document as not cached: fetched again, or rejected in offline mode.
     */
    internal fun cached(
        hash: String,
        name: String,
    ): Path? {
        val file = document(hash, name)
        return try {
            file.takeIf { it.exists() && sha256(it.readBytes()) == hash }
        } catch (_: IOException) {
            null
        }
    }

    /** Stores [body] as the document [name] with [hash], atomically, and returns its file. */
    internal fun store(
        hash: String,
        name: String,
        body: ByteArray,
    ): Path =
        document(hash, name).apply {
            parent.createDirectories()
            writeAtomically(body)
        }

    /**
     * Returns the file name the cache keeps the document at [url] under.
     *
     * It is the last path segment, without query or fragment, with every character other than `A-Za-z0-9._-` replaced
     * by `_`, so it is safe on any file system. A segment that is empty or only dots becomes `source`.
     */
    internal fun nameOf(url: String): String {
        val segment =
            url
                .substringBefore('#')
                .substringBefore('?')
                .substringAfterLast('/')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
        return segment.takeUnless { it.isEmpty() || it.all { char -> char == '.' } } ?: "source"
    }

    /** Returns where the document [name] with [hash] lives in the cache: `sha256/<hash>/<name>`. */
    private fun document(
        hash: String,
        name: String,
    ): Path = dir().resolve("sha256").resolve(hash).resolve(name)
}
