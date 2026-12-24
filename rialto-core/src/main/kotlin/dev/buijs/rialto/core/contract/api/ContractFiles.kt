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
package dev.buijs.rialto.core.contract.api

import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.diagnostics.api.Severity
import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.document.textOrNull
import dev.buijs.rialto.core.lock.api.RialtoLock
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.schema.ContractSchema
import dev.buijs.rialto.core.sources.api.RemoteSources
import dev.buijs.rialto.core.sources.api.SourcePath
import dev.buijs.rialto.core.sources.api.sqlMigrations
import dev.buijs.rialto.core.utilities.Glob
import dev.buijs.rialto.core.utilities.JsonPointer
import dev.buijs.rialto.core.utilities.codePointOrder
import dev.buijs.rialto.core.utilities.writtenFile
import dev.buijs.rialto.io.api.localPath
import dev.buijs.rialto.io.api.relativePath
import dev.buijs.rialto.io.api.relocatedPath
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import java.io.IOException
import java.nio.file.FileSystemException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isSameFileAs
import kotlin.io.path.name

/**
 * Reads a contract over several files and merges them into one document, the bundled form (K5).
 *
 * The `include` of the root lists the other files, which are called fragments. A contract without `include` is read as
 * it is.
 *
 * Only the authors of a contract see separate files. The JSON Schema, the model and the checks all work on the bundled
 * form. Every element keeps the file and line it was read from, so a diagnostic names the fragment (K5.5).
 *
 * [bundle] writes the bundled form to a file, for publishing or for tools that read one file.
 */
public object ContractFiles {
    /** The sections that are merged by name. Each name may be declared in only one file. */
    private val keyed =
        setOf(
            ContractKeys.TYPES,
            ContractKeys.SHAPES,
            ContractKeys.OPERATIONS,
            ContractKeys.EVENTS,
            ContractKeys.SUBSCRIPTIONS,
            ContractKeys.STREAMS,
            ContractKeys.STORAGE,
            ContractKeys.VIEWS,
        )

    /** The hint for a fragment with `info`, which is most often a bundle that was written below the root. */
    private const val WHOLE_CONTRACT =
        "A file with info is a whole contract. If this is a bundle, write it where include does not match it"

    /** The top-level keys that only the root may declare. */
    private val rootOnly =
        setOf(
            ContractKeys.INFO,
            ContractKeys.SOURCES,
            ContractKeys.INCLUDE,
        )

    /**
     * Reads the contract at [root] and returns its bundled form.
     *
     * The result is [Outcome.Nok] on any error. Examples are a root that cannot be read, an invalid `include`, an
     * include without a match, and a name that is declared twice. The whole contract is not checked against the JSON
     * Schema here.
     */
    public fun read(root: Path): Outcome<LocatedDocument> {
        val document =
            when (val read = LocatedDocument.readMapping(root)) {
                is Outcome.Nok -> return read
                is Outcome.Ok -> read.value
            }

        val include =
            document.root.get(ContractKeys.INCLUDE)
                ?: return Outcome.Ok(document)

        // A fragment is checked against the schema of one version, so the version of the root comes first.
        val unsupported = ContractSchema.checkVersion(document)
        if (unsupported.isNotEmpty()) {
            return Outcome.Nok(unsupported)
        }

        // The bundled form drops `include`, so the JSON Schema of the whole contract never sees it: it is checked here.
        val invalid =
            ContractSchema.check(
                schema = ContractSchema.include,
                node = include,
                document = document,
                at = "/${ContractKeys.INCLUDE}",
            )

        return if (invalid.isNotEmpty()) {
            Outcome.Nok(invalid)
        } else {
            val matches = matches(root, include)
            val unmatched = unmatched(include, matches, document)
            val bundle = Bundle(document).apply { inReadingOrder(root, matches).forEach(::add) }
            Outcome.of(bundle.document(), unmatched + bundle.diagnostics)
        }
    }

    /**
     * Returns every file that a run over the contract at [root] depends on.
     *
     * Build tools use this to track their inputs. The result holds:
     * - the root
     * - its lock ([RialtoLock], K4.6)
     * - its fragments
     * - its local sources, with each migration that a path with `*` matches as a separate file (K1.9)
     *
     * A remote source is not in the result, because its hash is in the lock (K4).
     *
     * A root that does not exist gives only the root itself. A root that cannot be read gives the root and its lock, so
     * a build still notices when either changes.
     *
     * A local source is left out when its path is invalid or its migrations cannot be listed. A source file that does
     * not exist is still in the result.
     */
    public fun inputs(root: Path): List<Path> {
        if (!root.exists()) {
            return listOf(root)
        }

        val base = root.toAbsolutePath().parent
        val lock = RialtoLock.of(root).file
        val document =
            when (val read = LocatedDocument.readMapping(root)) {
                is Outcome.Nok -> return listOf(root, lock)
                is Outcome.Ok -> read.value
            }

        val sources = document.root.path(ContractKeys.SOURCES).flatMap { localSource(base, it) }

        return buildList {
            add(root)
            add(lock)
            addAll(fragmentsOf(root, document))
            addAll(sources)
        }
    }

    /**
     * Returns the files of [source], which is none for a remote source.
     *
     * The result is also empty when the path is invalid or its migrations cannot be listed, which the validation
     * reports. A single file is returned without checking that it exists.
     */
    private fun localSource(
        base: Path,
        source: JsonNode,
    ): List<Path> {
        val path = source.path(ContractKeys.PATH).textOrNull() ?: return emptyList()
        val sql = source.path(ContractKeys.KIND).textOrNull() == ContractValues.SQL
        return try {
            when (SourcePath.of(path, sql)) {
                SourcePath.REMOTE -> emptyList()
                SourcePath.MIGRATIONS -> sqlMigrations(base, path)
                SourcePath.FILE -> listOf(localPath(base, path))
            }
        } catch (_: IOException) {
            emptyList()
        }
    }

    /** Returns the fragments of the contract at [root], or none when it has no `include` or cannot be read. */
    internal fun fragments(root: Path): List<Path> =
        when (val read = LocatedDocument.readMapping(root)) {
            is Outcome.Nok -> emptyList()
            is Outcome.Ok -> fragmentsOf(root, read.value)
        }

    /** Returns the fragments that the `include` of [document] matches, in reading order, or none without `include`. */
    private fun fragmentsOf(
        root: Path,
        document: LocatedDocument,
    ): List<Path> {
        val include = document.root.get(ContractKeys.INCLUDE) ?: return emptyList()
        return inReadingOrder(root, matches(root, include))
    }

    /**
     * Writes the bundled form of the contract at [root] to [output], without validating the whole contract.
     *
     * This is `rialto bundle --no-validate`.
     *
     * **Format.** The output is JSON when its name ends in `.json`, otherwise YAML. Local source paths are rewritten
     * relative to the output.
     *
     * **Checks.** Only the format version and the JSON Schema are checked (K5.6), so the contract may still have other
     * errors. [ContractValidator.bundle][dev.buijs.rialto.core.contract.api.ContractValidator.bundle] validates the
     * contract first.
     *
     * **Sources.** Sources are not loaded, and a remote source keeps its URL. Bundling therefore needs neither the
     * network nor the cache.
     *
     * **Lock.** The pins of the remote sources are copied into the lock of [output] ([RialtoLock.copy]). A remote source
     * that the lock of [root] does not pin yet is pinned when somebody validates [output].
     *
     * @return [Outcome.Ok] with [output] when the file was written. The result is [Outcome.Nok], and [output] is not
     *   written, when the files cannot be read and merged, when a check fails or when the pins cannot be copied.
     * @throws java.io.IOException when [output] or its directory cannot be written, or when [refuseInput] refuses
     *   [output]. This is not a finding about the contract, so it is not part of the outcome.
     */
    public fun bundle(
        root: Path,
        output: Path,
    ): Outcome<Path> {
        val read =
            when (val read = read(root)) {
                is Outcome.Nok -> return read
                is Outcome.Ok -> read
            }

        val document = read.value
        val invalid = ContractSchema.checkContract(document)
        if (invalid.isNotEmpty()) {
            return Outcome.Nok(read.diagnostics + invalid)
        }

        return Outcome.of(output, read.diagnostics + write(root, document, output))
    }

    /**
     * Writes [document] to [output], with its local source paths rewritten relative to [output].
     *
     * [document] is the bundled form of the contract at [root], and has passed the JSON Schema. The pins of [root] are
     * copied into the lock of [output].
     *
     * @return the findings of copying the pins. When there are any, [output] is not written.
     * @throws java.io.IOException in the same cases as [bundle]
     */
    internal fun write(
        root: Path,
        document: LocatedDocument,
        output: Path,
    ): List<Diagnostic> {
        refuseInput(inputs(root), listOfNotNull(output, RialtoLock.targetOf(from = root, to = output)))
        val target = output.toAbsolutePath().normalize().parent
        // Local source paths are relative to the contract, so they follow it to its new place. The schema passed, so
        // every source is a mapping with a path.
        val from = root.toAbsolutePath().normalize().parent
        val bundled = document.root.deepCopy()
        bundled.path(ContractKeys.SOURCES).forEach { source ->
            val path = source.path(ContractKeys.PATH).asString()
            if (!RemoteSources.isRemote(path)) {
                (source as ObjectNode).put(ContractKeys.PATH, relocatedPath(path, from, target))
            }
        }

        // The lock first: without its pins, the bundle would read whatever a remote source holds now.
        target.createDirectories()
        val findings = RialtoLock.copy(from = root, to = output)
        if (findings.isEmpty()) {
            ContractWriter.write(bundled, output)
        }

        return findings
    }

    /**
     * Checks that a run can write each of its [outputs] without losing another file.
     *
     * **Inputs.** No output may be one of the [files] that the run reads, such as the [inputs] of a contract. Writing to
     * such a file would replace the work of the author, including the comments and `include`. An input that is still
     * missing counts too, because the run would then read what it wrote itself.
     *
     * **Locks.** The run also writes or removes locks, so these belong in [outputs] too ([RialtoLock.targetOf]).
     *
     * **Links.** The check recognizes a file under another name, such as a symbolic link to it. The links of an output
     * are followed in the same way as when writing. The file system itself may refuse a long chain of links that the
     * write still accepts.
     *
     * @throws FileSystemException when an output is one of [files] or the same file as another output, or when it has
     *   too many links to find out
     */
    public fun refuseInput(
        files: List<Path>,
        outputs: List<Path>,
    ) {
        val (present, missing) = files.partition { it.exists() }
        val awaited = missing.mapNotNull(::pathOfMissing)
        val written = mutableMapOf<Path, Path>()
        outputs.forEach { output ->
            val target = output.writtenFile()
            val isInput = if (target.exists()) present.any { it.isSameFileAs(target) } else target in awaited
            if (isInput) {
                throw refusal(output, "is read for this contract")
            }

            written.put(target, output)?.let { throw refusal(output, "is the same file as ${it.name}") }
        }
    }

    /** Returns the path where the [missing] input would be, or null when its links lead nowhere, such as a loop. */
    private fun pathOfMissing(missing: Path): Path? =
        try {
            missing.writtenFile()
        } catch (_: IOException) {
            null
        }

    /** Returns the exception that refuses to write [output] for [reason]. */
    private fun refusal(
        output: Path,
        reason: String,
    ) = FileSystemException("$output", null, "${output.name} $reason; write to another file")

    /**
     * Returns the files that each pattern of [include] matches, in the order of the patterns.
     *
     * A pattern that is not text is skipped.
     */
    private fun matches(
        root: Path,
        include: JsonNode,
    ): List<Match> {
        val base = root.toAbsolutePath().normalize().parent
        // A pattern that is no text is RIALTO-K002 where the include is checked; a build may ask before that.
        return include.values().mapNotNull { it.textOrNull() }.map { pattern ->
            try {
                // A fragment lies below the root's directory, and is never the root itself, whatever name it has.
                val self = root.toRealPath()
                val files = Glob.below(base, pattern).map { Fragment(it, it.toRealPath()) }
                Match(files.filter { it.real != self })
            } catch (e: IOException) {
                Match(files = emptyList(), problem = "cannot be read: ${e.message}")
            }
        }
    }

    /**
     * The files that one pattern of `include` matches.
     *
     * @property problem why the pattern has no files, only used when [files] is empty
     */
    private class Match(
        val files: List<Fragment>,
        val problem: String = "matches no file",
    )

    /**
     * A file that `include` matches.
     *
     * @property path the path as the pattern finds it
     * @property real the path without links, in the case of the directory. One file can have several paths, for example
     *   `Types.yaml` for `types.yaml` on macOS and Windows.
     */
    private class Fragment(
        val path: Path,
        val real: Path,
    )

    /** Returns a [Code.INCLUDE_NO_MATCH] error for each pattern of [include] whose entry in [matches] has no files. */
    private fun unmatched(
        include: JsonNode,
        matches: List<Match>,
        document: LocatedDocument,
    ): List<Diagnostic> =
        matches.mapIndexedNotNull { index, match ->
            if (match.files.isEmpty()) {
                Diagnostic(
                    severity = Severity.ERROR,
                    code = Code.INCLUDE_NO_MATCH,
                    message = "include '${include.get(index).asString()}' ${match.problem}",
                    location = document.locate("/${ContractKeys.INCLUDE}/$index"),
                )
            } else {
                null
            }
        }

    /** Returns each fragment of [matches] once, sorted by relative path. This is the reading order. */
    private fun inReadingOrder(
        root: Path,
        matches: List<Match>,
    ): List<Path> {
        val base = root.toAbsolutePath().normalize().parent
        return matches
            .flatMap { it.files }
            .sortedWith(compareBy(codePointOrder) { relativePath(base, it.path) })
            .distinctBy { it.real }
            .map { it.path }
    }

    /**
     * The root with the fragments merged into it, in the order they are added.
     *
     * Each fragment is first checked on its own, for its version, root-only keys and the fragment schema. Then it is
     * merged:
     * - The elements of a section with names, such as `types`, join that section.
     * - The `mappings` are appended.
     * - Any other section may come from only one file.
     *
     * [owner] remembers which file declared what. A name that is declared twice is reported with the file of its first
     * declaration.
     */
    private class Bundle(
        private val root: LocatedDocument,
    ) {
        private val merged = root.root.deepCopy().apply { remove(ContractKeys.INCLUDE) }

        private val positions =
            root.positions
                .filterKeys {
                    it != "/${ContractKeys.INCLUDE}" &&
                        !it.startsWith("/${ContractKeys.INCLUDE}/")
                }.toMutableMap()

        /** The file that declared each element of a keyed section (`types/Thing`) and each other top-level key. */
        private val owner = mutableMapOf<String, Path>()

        private val collected = Diagnostics()

        /** Every finding of the fragments added so far, in order. */
        val diagnostics: List<Diagnostic> get() = collected.all

        init {
            merged.propertyNames().forEach { key ->
                if (key in keyed) {
                    merged.get(key).propertyNames().forEach { owner["$key/$it"] = root.file }
                } else if (key != ContractKeys.MAPPINGS) {
                    owner[key] = root.file
                }
            }
        }

        /**
         * Merges the fragment [file] into the bundle and collects its errors.
         *
         * The whole fragment is left out when it cannot be read or breaks the fragment schema. The same goes for a
         * fragment with a root-only key or another version than the root.
         *
         * When only a name or a section was declared before, that element is left out and the rest is merged.
         */
        fun add(file: Path) {
            when (val read = LocatedDocument.readMapping(file)) {
                is Outcome.Nok -> read.diagnostics.forEach(collected::add)
                is Outcome.Ok -> add(read.value)
            }
        }

        fun document(): LocatedDocument = LocatedDocument(root.file, merged, positions)

        /** Merges [fragment] into the bundle, or only collects its errors when it has to be left out. */
        private fun add(fragment: LocatedDocument) {
            val errors = errorsOf(fragment)
            errors.forEach(collected::add)
            if (errors.isNotEmpty()) {
                return
            }

            fragment.root.properties().forEach { (key, value) ->
                when (key) {
                    ContractKeys.RIALTO -> Unit
                    in keyed -> section(fragment, key, value)
                    ContractKeys.MAPPINGS -> mappings(fragment, value as ArrayNode)
                    else -> single(fragment, key, value)
                }
            }
        }

        /**
         * Returns the errors for which the whole [fragment] is left out, or none.
         *
         * A check only runs when the checks before it found nothing. A fragment of another version, for example, is not
         * judged by the schema of this one.
         */
        private fun errorsOf(fragment: LocatedDocument): List<Diagnostic> =
            otherVersion(fragment)
                .ifEmpty { rootKeys(fragment) }
                .ifEmpty { ContractSchema.check(ContractSchema.fragment, fragment.root, fragment) }

        /** Returns the error for a [fragment] with another version than the root, or nothing. */
        private fun otherVersion(fragment: LocatedDocument): List<Diagnostic> {
            val version = fragment.root.path(ContractKeys.RIALTO).asString("")
            val expected = root.root.path(ContractKeys.RIALTO).asString("")
            if (version == expected) {
                return emptyList()
            }

            return listOf(
                Diagnostic(
                    severity = Severity.ERROR,
                    code = Code.UNSUPPORTED_VERSION,
                    message = "Fragment has format '$version', the root '$expected'",
                    location = fragment.locate("/${ContractKeys.RIALTO}"),
                ),
            )
        }

        /** Returns an error for each key of [fragment] that belongs in the root. */
        private fun rootKeys(fragment: LocatedDocument): List<Diagnostic> =
            fragment.root
                .propertyNames()
                .filter { it in rootOnly }
                .map { key ->
                    Diagnostic(
                        severity = Severity.ERROR,
                        code = Code.FRAGMENT_ROOT_KEY,
                        message = "'$key' belongs in the root, not in a fragment",
                        location = fragment.locate("/${JsonPointer.segment(key)}"),
                        hint = WHOLE_CONTRACT.takeIf { key == ContractKeys.INFO },
                    )
                }

        private fun section(
            fragment: LocatedDocument,
            key: String,
            value: JsonNode,
        ) {
            // A section of the root that is no mapping stays as it is: the JSON Schema reports it afterward, and
            // replacing it by the elements of the fragment would hide the mistake.
            val section =
                when (val existing = merged.get(key)) {
                    null -> merged.putObject(key)
                    is ObjectNode -> existing
                    else -> return
                }

            value.properties().forEach { (name, element) ->
                val pointer = "/$key/${JsonPointer.segment(name)}"
                val previous = owner["$key/$name"]
                if (previous != null) {
                    collected.error(
                        code = Code.DUPLICATE_NAME,
                        message = "'$name' is already declared under $key in ${relative(previous)}",
                        location = fragment.locate(pointer),
                    )
                    return@forEach
                }

                owner["$key/$name"] = fragment.file
                section.set(name, element)
                copy(fragment, element, pointer, pointer)
            }
        }

        private fun mappings(
            fragment: LocatedDocument,
            value: ArrayNode,
        ) {
            // As for a section: `mappings` of the root that is no list stays for the JSON Schema to report.
            val mappings =
                when (val existing = merged.get(ContractKeys.MAPPINGS)) {
                    null -> merged.putArray(ContractKeys.MAPPINGS)
                    is ArrayNode -> existing
                    else -> return
                }

            value.forEachIndexed { index, mapping ->
                val section = "/${ContractKeys.MAPPINGS}"
                copy(fragment, mapping, "$section/$index", "$section/${mappings.size()}")
                mappings.add(mapping)
            }
        }

        private fun single(
            fragment: LocatedDocument,
            key: String,
            value: JsonNode,
        ) {
            val pointer = "/${JsonPointer.segment(key)}"
            val previous = owner[key]
            if (previous != null) {
                collected.error(
                    code = Code.SECTION_TWICE,
                    message = "'$key' is already declared in ${relative(previous)}; it belongs in one file",
                    location = fragment.locate(pointer),
                )
                return
            }

            owner[key] = fragment.file
            merged.set(key, value)
            copy(fragment, value, pointer, pointer)
        }

        /** Returns [file] relative to the root's directory, as a contract author reads it. */
        private fun relative(file: Path): String = relativePath(root.file.toAbsolutePath().parent, file)

        /**
         * Copies the positions of [element] and everything in it from [fragment] to the bundle.
         *
         * The element is at the pointer [from] in the fragment and at [to] in the bundle. Only the element itself is
         * walked, not all positions of the fragment, because each of the many elements is copied separately.
         */
        private fun copy(
            fragment: LocatedDocument,
            element: JsonNode,
            from: String,
            to: String,
        ) {
            positions[to] = fragment.positions.getValue(from)
            element.properties().forEach { (name, value) ->
                val segment = JsonPointer.segment(name)
                copy(fragment, value, "$from/$segment", "$to/$segment")
            }

            if (element is ArrayNode) {
                element.forEachIndexed { index, value -> copy(fragment, value, "$from/$index", "$to/$index") }
            }
        }
    }
}
