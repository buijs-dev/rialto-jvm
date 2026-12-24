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

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import dev.buijs.rialto.core.diagnostics.api.Location
import dev.buijs.rialto.core.diagnostics.api.Severity
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.sources.api.RemoteSources
import dev.buijs.rialto.core.sources.remote.RialtoCache
import dev.buijs.rialto.core.utilities.FileLocks
import dev.buijs.rialto.core.utilities.contractName
import dev.buijs.rialto.core.utilities.isSha256
import dev.buijs.rialto.core.utilities.listedName
import dev.buijs.rialto.core.utilities.writtenFile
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
 * lock. [update] also reads the lock again first, so a change never starts from old content. The file locks are in the
 * cache ([RialtoCache]), so builds with different caches can still overwrite each other's change.
 */
public class RialtoLock internal constructor(
    public val file: Path,
    /** The file name of the root this lock belongs to, written under `contract` (K4.7). */
    public val contract: String,
    /** How long [update] and [replace] wait for another run that is changing the lock. */
    private val timeout: Duration = FileLocks.TIMEOUT,
) {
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
     * The lock is only written when [change] makes a difference, and removed when the result has no sources. No other
     * thread or process can write the lock in between.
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
            if (after != before) {
                checkWritable(root)
                write(after)
            }

            after
        }

    /**
     * Replaces the content of the lock with [content], or removes the lock when [content] has no sources.
     *
     * A lock that already holds [content] stays as it is. A lock that cannot be read stays too, because it may be the
     * lock of another contract (K4.7).
     *
     * @throws IOException in the same cases as [update]
     */
    internal fun replace(content: Content) {
        update { content }
    }

    /** Writes [content] to the lock, or removes the lock when [content] has no sources. */
    private fun write(content: Content) {
        if (content.sources.isEmpty()) {
            Files.deleteIfExists(file)
        } else {
            file.writeAtomically(text(contract, content).toByteArray())
        }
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
         *
         * **Case.** Some file systems find `Order.yaml` as `order.yaml` too. The lock is then named after the file as the
         * directory lists it, so every spelling of [root] gives the same lock.
         */
        public fun of(
            root: Path,
            timeout: Duration = FileLocks.TIMEOUT,
        ): RialtoLock {
            val name = root.listedName()
            return RialtoLock(root.toAbsolutePath().resolveSibling(fileName(name)), name, timeout)
        }

        /**
         * Copies the pins of the contract at [from] into the lock of [to], a contract with the same remote sources (K4).
         *
         * With a copy of the pins, [to] reads the same documents as [from], and not whatever is current. The directory
         * of [to] must exist.
         *
         * **Existing lock.** The copy replaces an earlier lock of [to]. That lock is removed when [from] has no pins or
         * is null. The new lock names [to] as its contract (K4.7). A lock that cannot be read stays as it is, because it
         * may be the lock of another contract.
         *
         * **Shared lock.** [from] and [to] can have the same lock file, also through a linked directory. This is an
         * error when there are pins, because one lock pins the sources of one contract. It is also an error when the lock
         * names [from] as its contract, because [to] could not read it then. Any other lock without pins stays as it is.
         *
         * @return a `RIALTO-K010` when the lock of [from] cannot be read or the lock of [to] cannot be written, and
         *   otherwise nothing
         */
        public fun copy(
            from: Path?,
            to: Path,
        ): List<Diagnostic> {
            val target = of(to)
            return if (from == null) writing(target) { target.replace(Content()) } else copy(of(from), target)
        }

        /**
         * Returns the lock file that [copy] writes or removes for [to], or null when [from] has that same lock.
         *
         * @throws IOException when a lock has too many links to find out, or when its directory cannot be read
         */
        public fun targetOf(
            from: Path?,
            to: Path,
        ): Path? {
            val target = of(to).file
            val shared = from != null && of(from).file.writtenFile() == target.writtenFile()
            return target.takeUnless { shared }
        }

        /** Copies the pins of the lock [from] into the lock [to], see the public [copy]. */
        private fun copy(
            from: RialtoLock,
            to: RialtoLock,
        ): List<Diagnostic> {
            val pins =
                try {
                    from.read()
                } catch (e: Unreadable) {
                    return listOf(unusable(from.file, "Cannot read the lock ${from.file}: ${e.reason}"))
                }

            return writing(to) {
                when {
                    from.file.writtenFile() != to.file.writtenFile() -> to.replace(pins)
                    pins.sources.isNotEmpty() -> throw Unreadable("it is the lock of ${from.contract}")
                    // Without pins the two can share a lock, unless it names the contract at [from].
                    else -> to.read()
                }
            }
        }

        /** Runs [change], which writes [lock], and returns the finding when that is not possible. */
        private fun writing(
            lock: RialtoLock,
            change: () -> Unit,
        ): List<Diagnostic> =
            try {
                change()
                emptyList()
            } catch (e: IOException) {
                listOf(
                    unusable(lock.file, "$UNWRITTEN: ${osMessage(e)}")
                        .copy(hint = UNWRITTEN_HINT),
                )
            }

        /** Returns the `RIALTO-K010` finding [message] about the lock [file]. */
        private fun unusable(
            file: Path,
            message: String,
        ): Diagnostic =
            Diagnostic(
                severity = Severity.ERROR,
                code = Code.LOCK_UNUSABLE,
                message = message,
                location = Location(file),
            )

        private const val UNWRITTEN = "The lock of the output cannot be written"
        private const val UNWRITTEN_HINT =
            "Write to another file. If no other contract needs this lock, repair or remove it"

        /**
         * Returns the file name of the lock of a root named [root] (K4.6).
         *
         * The suffix `.rialto.lock` takes the place of the suffix of the contract, see [contractName].
         *
         * For example: `shipment.rialto.yaml` and `shipment.yaml` both give `shipment.rialto.lock`, and `api.txt` gives
         * `api.txt.rialto.lock`.
         */
        internal fun fileName(root: String): String = contractName(root) + SUFFIX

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
