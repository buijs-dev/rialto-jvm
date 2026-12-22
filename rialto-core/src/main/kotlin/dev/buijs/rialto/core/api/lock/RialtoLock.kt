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

package dev.buijs.rialto.core.api.lock

import dev.buijs.rialto.core.api.sources.RemoteSources
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.sources.remote.RialtoCache
import dev.buijs.rialto.core.utilities.FileLocks
import dev.buijs.rialto.core.utilities.isSha256
import dev.buijs.rialto.io.api.osMessage
import dev.buijs.rialto.io.api.writeAtomically
import tools.jackson.core.JacksonException
import tools.jackson.core.StreamReadFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.MissingNode
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.io.path.exists
import kotlin.io.path.readText

/**
 * The lock of a contract, a file with the SHA-256 of every remote source (K4).
 *
 * The lock is committed with the contract and records which upstream versions were accepted. [RemoteSources] decides
 * what to pin. This class only reads and writes the file.
 *
 * **File.** [file] lies next to the root and is named after it ([of], K4.6). The hashes are under `sources`. From slice
 * 10 the lock also holds the generator pins.
 *
 * **Owner.** The lock names its root under `contract` (K4.7), so contracts in one directory never share a lock. A lock
 * that was copied along with another contract is rejected.
 *
 * **Changes.** Builds may run at the same time, such as Gradle and the command line on the same checkout. Every change
 * therefore holds a file lock ([FileLocks]) and replaces the file atomically, so a reader never sees a half-written
 * lock. [update] also reads the lock again first, so a change never starts from old content.
 */
public class RialtoLock internal constructor(
    public val file: Path,
    /** The file name of the root this lock belongs to, written under `contract` (K4.7). */
    public val contract: String,
    /** How long [update] and [replace] wait for another run that is changing the lock. */
    private val timeout: Duration = FileLocks.TIMEOUT,
) {
    /**
     * Thrown when the lock exists but cannot be used, with the [reason] (K4.5).
     *
     * Examples are a directory in its place and a file that is not a lock.
     */
    public class Unreadable(
        public val reason: String,
    ) : IOException(reason)

    /**
     * Thrown when writing the lock would drop keys that a newer version of Rialto added.
     *
     * This version can still read such a lock.
     */
    internal class NewerVersion(
        message: String,
    ) : IOException(message)

    /**
     * The content of the lock.
     *
     * @property sources the hash of every remote source, by URL
     */
    public data class Content(
        val sources: Map<String, String> = emptyMap(),
    )

    /**
     * Returns the content of the lock, which is empty when there is no lock.
     *
     * A document that is empty, holds only comments or is `~` counts as an empty lock.
     *
     * @throws Unreadable when the file cannot be read, is not a lock, or belongs to another contract (K4.7). The
     *   message tells an author what is wrong.
     */
    public fun read(): Content = contentOf(document())

    /**
     * Returns the document of the lock, or the missing node when there is no lock.
     *
     * @throws Unreadable when the file is a directory, cannot be read or is not valid YAML
     */
    private fun document(): JsonNode {
        if (Files.isDirectory(file)) {
            throw Unreadable("it is a directory")
        }

        if (!file.exists()) {
            return MissingNode.getInstance()
        }

        return try {
            // A URL twice, as a merge that keeps both lines leaves, would pin two versions: neither is chosen.
            ContractMapper.yaml
                .reader()
                .with(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .readTree(file.readText())
        } catch (e: JacksonException) {
            throw Unreadable("not valid YAML: ${e.originalMessage}")
        } catch (e: IOException) {
            throw Unreadable(osMessage(e))
        }
    }

    /**
     * Returns the content of [root], the document of the lock.
     *
     * @throws Unreadable when [root] is not a lock, or belongs to another contract (K4.7)
     */
    private fun contentOf(root: JsonNode): Content =
        when {
            // An empty document, or one with only comments, is the missing node; `~` is null.
            root.isAbsent() -> Content()
            root.isObject -> Content(sources(root.path(SOURCES))).also { checkOwner(root.path(CONTRACT), it) }
            else -> throw Unreadable("not a mapping")
        }

    /**
     * Checks that writing the lock loses nothing of [root], its present document.
     *
     * A newer version of Rialto may have written top-level keys that this version does not know. A write would drop
     * them.
     *
     * @throws NewerVersion when [root] has such a key
     */
    private fun checkWritable(root: JsonNode) {
        val unknown = unknownKeys(root)
        if (unknown.isNotEmpty()) {
            throw NewerVersion("it was written by a newer Rialto, which also locks ${unknown.joinToString()}")
        }
    }

    /**
     * Checks that the lock belongs to this contract (K4.7).
     *
     * A lock with entries must name the contract under `contract`. A lock without entries pins nothing, so there the
     * name may be missing.
     *
     * @throws Unreadable when the name is missing but required, is not text, or is that of another contract
     */
    private fun checkOwner(
        owner: JsonNode,
        content: Content,
    ) {
        when {
            owner.isAbsent() -> {
                if (content.sources.isNotEmpty()) {
                    throw Unreadable("it names no contract")
                }
            }
            !owner.isString -> {
                throw Unreadable("contract is not a file name")
            }
            owner.asString() != contract -> {
                throw Unreadable("it belongs to ${owner.asString()}")
            }
        }
    }

    /**
     * Applies [change] to the present content of the lock and returns the result.
     *
     * The lock is only written when [change] makes a difference. No other thread or process can write the lock in
     * between.
     *
     * @throws Unreadable when the lock cannot be used, as in [read]
     * @throws NewerVersion when the lock has to be written but has keys of a newer version
     * @throws FileLocks.Timeout when another run holds the file lock longer than the timeout
     * @throws IOException when the lock or its file lock cannot be written
     */
    internal fun update(change: (Content) -> Content): Content =
        FileLocks.exclusive(file, RialtoCache.locks(), timeout) {
            val root = document()
            val before = contentOf(root)
            val after = change(before)
            // Without a lock, before is empty: an empty result is no change and writes no lock.
            if (after != before) {
                checkWritable(root)
                file.writeAtomically(text(contract, after).toByteArray())
            }

            after
        }

    /**
     * Replaces the content of the lock with [content], or removes the lock when [content] has no sources.
     *
     * A lock that cannot be read is replaced too. A lock with keys of a newer version stays as it is when it already
     * holds [content]. No other thread or process can write the lock in between.
     *
     * @throws Unreadable when the lock is a directory or belongs to another contract (K4.7). This also goes for a lock
     *   with keys of a newer version whose content cannot be used.
     * @throws NewerVersion when the lock has keys of a newer version and does not hold [content] yet
     * @throws FileLocks.Timeout when another run holds the file lock longer than the timeout
     * @throws IOException when the lock cannot be written or removed
     */
    public fun replace(content: Content) {
        FileLocks.exclusive(file, RialtoCache.locks(), timeout) {
            if (Files.isDirectory(file)) {
                throw Unreadable("it is a directory")
            }

            if (keeps(content)) {
                return@exclusive
            }

            if (content.sources.isEmpty()) {
                Files.deleteIfExists(file)
            } else {
                file.writeAtomically(text(contract, content).toByteArray())
            }
        }
    }

    /**
     * Returns whether the lock must stay as it is instead of being replaced by [content].
     *
     * This is true when the lock has keys of a newer version and already holds [content]. It is false for a lock that
     * cannot be read, which may be replaced.
     *
     * @throws Unreadable when the lock belongs to another contract, or has keys of a newer version and content that
     *   cannot be used
     * @throws NewerVersion when the lock has keys of a newer version and other content than [content]
     */
    private fun keeps(content: Content): Boolean {
        val root =
            try {
                document()
            } catch (_: Unreadable) {
                return false
            }

        val owner = root.path(CONTRACT)
        if (owner.isString && owner.asString() != contract) {
            throw Unreadable("it belongs to ${owner.asString()}")
        }

        if (unknownKeys(root).isNotEmpty() && contentOf(root) == content) {
            return true
        }

        checkWritable(root)
        return false
    }

    /** Returns the top-level keys of [root], the document of the lock, that this version does not know. */
    private fun unknownKeys(root: JsonNode): List<String> = root.properties().map { it.key }.filterNot { it in KEYS }

    /** The result of [merge]. */
    internal sealed interface Merge {
        /** The lock holds the change. */
        data object Merged : Merge

        /** Another run changed the pins of [urls] too since the change began, so nothing was written. */
        data class Conflict(
            val urls: Set<String>,
        ) : Merge
    }

    /**
     * Applies the change of a run, from [base] to [next], to the lock as it is now.
     *
     * [base] holds the sources as the run read them at its start. Another run may have written the lock since then, so
     * [rebase] combines both changes. Nothing is written when they conflict.
     *
     * @throws IOException in the same cases as [update]
     */
    internal fun merge(
        base: Map<String, String>,
        next: Map<String, String>,
    ): Merge {
        var conflicts = emptySet<String>()
        update { current ->
            val rebased = rebase(base = base, ours = next, theirs = current.sources)
            conflicts = rebased.conflicts
            if (conflicts.isEmpty()) current.copy(sources = rebased.sources) else current
        }

        return if (conflicts.isEmpty()) Merge.Merged else Merge.Conflict(conflicts)
    }

    private fun sources(node: JsonNode): Map<String, String> =
        when {
            node.isAbsent() -> {
                emptyMap()
            }
            !node.isObject -> {
                throw Unreadable("sources is not a mapping")
            }
            else -> {
                node.properties().associate { (url, hash) ->
                    if (!hash.isString || !isSha256(hash.asString())) {
                        throw Unreadable("the hash of $url is not a SHA-256 in lower-case hex")
                    }

                    url to hash.asString()
                }
            }
        }

    private fun JsonNode.isAbsent(): Boolean = isMissingNode || isNull

    public companion object {
        /**
         * The result of [rebase].
         *
         * @property sources the sources to lock
         * @property conflicts the URLs that both runs changed in different ways
         */
        internal data class Rebased(
            val sources: Map<String, String>,
            val conflicts: Set<String>,
        )

        /**
         * Combines our change from [base] to [ours] with [theirs], the lock that another run wrote in the meantime.
         *
         * The result per source depends on who changed it since [base]:
         * - When only we changed the source, our change is applied.
         * - When only they changed the source, their change stays.
         * - When we dropped the source and they changed its hash, it stays, because their contract still uses it.
         * - When we pinned a new hash and they pinned another hash or dropped the source, it is a conflict.
         */
        internal fun rebase(
            base: Map<String, String>,
            ours: Map<String, String>,
            theirs: Map<String, String>,
        ): Rebased {
            val sources = theirs.toMutableMap()
            val conflicts = linkedSetOf<String>()
            for (url in base.keys + ours.keys) {
                val before = base[url]
                val after = ours[url]
                val now = theirs[url]
                when {
                    after == before || now == after -> Unit
                    now == before -> if (after == null) sources.remove(url) else sources[url] = after
                    after != null -> conflicts += url
                }
            }

            return Rebased(sources, conflicts)
        }

        private const val CONTRACT = "contract"
        private const val SOURCES = "sources"
        private val KEYS = setOf(CONTRACT, SOURCES)
        private const val SUFFIX = ".rialto.lock"

        /**
         * Returns the lock of the contract at [root], a file next to the root and named after it (K4.6).
         *
         * A change to the lock waits at most [timeout] for another run that is changing it.
         */
        public fun of(
            root: Path,
            timeout: Duration = FileLocks.TIMEOUT,
        ): RialtoLock {
            val name = root.fileName.toString()
            return RialtoLock(root.toAbsolutePath().resolveSibling(fileName(name)), name, timeout)
        }

        /**
         * Returns the file name of the lock of a root named [root] (K4.6).
         *
         * A trailing `.yaml`, `.yml` or `.json` is removed, and then a trailing `.rialto`. The suffix `.rialto.lock` is
         * added to what remains.
         *
         * For example: `shipment.rialto.yaml` and `shipment.yaml` both give `shipment.rialto.lock`, and `api.txt` gives
         * `api.txt.rialto.lock`.
         */
        internal fun fileName(root: String): String {
            val base =
                listOf(".yaml", ".yml", ".json")
                    .firstOrNull { root.endsWith(it) }
                    ?.let { root.removeSuffix(it) }
                    ?: root
            return base.removeSuffix(".rialto") + SUFFIX
        }

        /**
         * Returns the text of the lock of [contract] with [content].
         *
         * The text has a header comment, then `contract`, and then `sources` sorted by URL. The same content therefore
         * always gives the same bytes.
         */
        internal fun text(
            contract: String,
            content: Content,
        ): String =
            buildString {
                append("# Written by Rialto: the SHA-256 of every remote source of the contract (K4). ")
                appendLine("Commit this file;")
                appendLine("# `rialto sources update` accepts new versions.")
                appendLine("$CONTRACT: ${quoted(contract)}")
                if (content.sources.isEmpty()) {
                    appendLine("sources: {}")
                } else {
                    appendLine("sources:")
                }

                content.sources.toSortedMap().forEach { (url, hash) ->
                    appendLine("  ${quoted(url)}: \"$hash\"")
                }
            }

        /** Returns [text] as a YAML string in double quotes, so that any file name or URL is read back unchanged. */
        private fun quoted(text: String): String = ContractMapper.json.writeValueAsString(text)
    }
}
