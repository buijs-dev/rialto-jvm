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

import dev.buijs.rialto.core.lock.api.RialtoLock
import dev.buijs.rialto.core.utilities.sha256
import dev.buijs.rialto.io.api.writeAtomically
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readBytes

/**
 * The cache directory of the Rialto tooling.
 *
 * **Location.** The first of these that is set and not blank is used:
 * 1. the system property `rialto.cache`
 * 2. the environment variable `RIALTO_CACHE`
 * 3. `~/.cache/rialto`
 *
 * **Remote sources.** These are stored by content, as `sha256/<hash>/<file name>`. A pinned version can then be read
 * again without network (K4).
 *
 * **File locks.** These are in the directory `locks`. Runs that work on the same contract use them to take turns when
 * they change its lock ([RialtoLock]). Runs only take turns when they use the same cache.
 */
internal object RialtoCache {
    /** The longest file name in the cache. File systems take 255 bytes, and a file that is being written needs more. */
    private const val MAX_NAME = 100

    /** The names that Windows keeps for devices, in either case and with any extension. */
    private val DEVICE = Regex("(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?", RegexOption.IGNORE_CASE)

    /** Returns the root of the cache. */
    fun dir(): Path =
        dir(System.getProperty("rialto.cache"), System.getenv("RIALTO_CACHE"), System.getProperty("user.home"))

    /**
     * Returns the root of the cache, from the system [property], else the [environment] variable, else [home].
     *
     * An empty or blank value counts as not set. Otherwise, a CI variable without a value would make the working
     * directory the cache.
     */
    internal fun dir(
        property: String?,
        environment: String?,
        home: String,
    ): Path =
        listOfNotNull(property, environment)
            .firstOrNull { it.isNotBlank() }
            ?.let { Path.of(it).toAbsolutePath() }
            ?: Path.of(home, ".cache", "rialto")

    /** Returns the directory of the file locks. */
    internal fun locks(): Path = dir().resolve("locks")

    /**
     * Returns the cached document [name] with [hash], or null when there is no intact copy.
     *
     * A copy that cannot be read, or whose content no longer has [hash], counts as not cached. The caller then fetches
     * the document again, or rejects it in offline mode.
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

    /**
     * Stores [body] as the document [name] with [hash], and returns its file.
     *
     * The file is written atomically. An existing copy that is still intact is left alone, so a run never replaces a
     * file that another run is reading.
     *
     * @throws IOException when the cache cannot be written
     */
    internal fun store(
        hash: String,
        name: String,
        body: ByteArray,
    ): Path =
        cached(hash, name) ?: document(hash, name).apply {
            parent.createDirectories()
            writeAtomically(body)
        }

    /**
     * Returns the file name under which the cache stores the document at [url].
     *
     * This is the last path segment of [url], without query or fragment. Every character other than `A-Za-z0-9._-`
     * becomes `_`, so the name is safe on any file system. Of a long segment only the last [MAX_NAME] characters are
     * kept, with the extension. A segment that is empty or has only dots becomes `source`.
     *
     * Windows keeps some names for devices, such as `con` and `nul.json`. Such a name starts with `_` in the cache.
     */
    internal fun nameOf(url: String): String {
        val segment =
            url
                .substringBefore('#')
                .substringBefore('?')
                .substringAfterLast('/')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .takeLast(MAX_NAME)
        return when {
            segment.all { it == '.' } -> "source"
            DEVICE.matches(segment) -> "_$segment"
            else -> segment
        }
    }

    /** Returns the place of the document [name] with [hash] in the cache, which is `sha256/<hash>/<name>`. */
    private fun document(
        hash: String,
        name: String,
    ): Path = dir().resolve("sha256").resolve(hash).resolve(name)
}
