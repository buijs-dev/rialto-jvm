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
package dev.buijs.rialto.core.api

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.diagnostics.Diagnostic
import dev.buijs.rialto.core.api.diagnostics.Outcome
import dev.buijs.rialto.core.api.diagnostics.Severity
import dev.buijs.rialto.core.api.document.LocatedDocument
import dev.buijs.rialto.core.api.lock.RialtoLock
import dev.buijs.rialto.core.api.sources.RemoteSources
import dev.buijs.rialto.core.api.sources.sqlMigrations
import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.document.textOrNull
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.schema.ContractSchema
import dev.buijs.rialto.core.utilities.Glob
import dev.buijs.rialto.core.utilities.JsonPointer
import dev.buijs.rialto.core.utilities.codePointOrder
import dev.buijs.rialto.io.api.localPath
import dev.buijs.rialto.io.api.relativePath
import dev.buijs.rialto.io.api.relocatedPath
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import java.io.IOException
import java.nio.file.FileSystemException
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isSameFileAs

/**
 * Reads a contract over several files (K5) and merges the root and its fragments into the bundled form.
 *
 * The fragments are the files the root's `include` lists; a contract without `include` is read as it is. Every
 * element keeps the file and line it was read from, so diagnostics name the fragment (K5.5).
 *
 * A large contract can be split over files for its authors, but everything after reading works on one document: the
 * JSON Schema, the model and the checks never know there were several files. Splitting is a matter of authoring, not
 * of meaning. [bundle] writes that one document, for publishing or for tools that read one file.
 */
public object ContractFiles {
    /** The sections merged per name; each name is declared in one file only. */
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
     * It is [Outcome.Nok] when the root cannot be read, and on any other error, such as an invalid `include`, an
     * include without a match, or a name declared twice. The JSON Schema of the whole contract is not checked here.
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
     * Returns every file a run over the contract at [root] depends on, for build tools that track their inputs.
     *
     * These are the root, its lock ([RialtoLock], K4.6), its fragments and its local sources, with a migrations glob
     * (K1.9) given as each file it matches. A remote source is tracked through its hash in the lock (K4). A root that
     * does not exist yields only itself; one that cannot be read yields itself and its lock, so a build still notices
     * when either changes. A local source that cannot be read is left out.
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

        val sources =
            document.root
                .path(ContractKeys.SOURCES)
                .mapNotNull { it.path(ContractKeys.PATH).textOrNull() }
                .filterNot(RemoteSources::isRemote)
                .flatMap { localSource(base, it) }

        return buildList {
            add(root)
            add(lock)
            addAll(fragmentsOf(root, document))
            addAll(sources)
        }
    }

    /** Returns the files of the local source at [path]; none when it cannot be read, which the validation reports. */
    private fun localSource(
        base: Path,
        path: String,
    ): List<Path> =
        try {
            if ('*' in path) {
                sqlMigrations(base, path)
            } else {
                listOf(localPath(base, path))
            }
        } catch (_: IOException) {
            emptyList()
        }

    /** Returns the fragments of the contract at [root]; empty without `include` or when the root cannot be read. */
    internal fun fragments(root: Path): List<Path> =
        when (val read = LocatedDocument.readMapping(root)) {
            is Outcome.Nok -> emptyList()
            is Outcome.Ok -> fragmentsOf(root, read.value)
        }

    /** Returns the fragments the `include` of [document] matches, in reading order; empty without `include`. */
    private fun fragmentsOf(
        root: Path,
        document: LocatedDocument,
    ): List<Path> {
        val include = document.root.get(ContractKeys.INCLUDE) ?: return emptyList()
        return inReadingOrder(root, matches(root, include))
    }

    /**
     * Writes the bundled form of the contract at [root] to [output] (`rialto bundle --no-validate`).
     *
     * The output is JSON when its name ends in `.json`, otherwise YAML, and local source paths are rewritten relative
     * to it. The result is [Outcome.Ok] with [output] when the file was written, and [Outcome.Nok] when the files
     * cannot be read and merged, or the bundled form has an unsupported version or is not valid against the JSON
     * Schema (K5.6); then nothing is written.
     *
     * Sources are not loaded: a remote source keeps its URL, so bundling needs neither the network nor the cache, and
     * the contract may have errors that the JSON Schema does not see.
     * [ContractValidator.bundle][dev.buijs.rialto.core.api.ContractValidator.bundle] validates it first.
     *
     * @throws java.io.IOException when [output] or its directory cannot be written, or [output] is one of the [inputs]
     *   of the contract. That is not a finding about the contract, so it is not part of the outcome.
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

        refuseInput(root, output)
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

        ContractWriter.write(bundled, output)
        return Outcome.Ok(output, read.diagnostics)
    }

    /**
     * Throws when [output] is one of the [inputs] of the contract at [root], under any name.
     *
     * Writing there would replace what the author wrote, its comments and `include` too.
     *
     * @throws FileSystemException when it is
     */
    public fun refuseInput(
        root: Path,
        output: Path,
    ) {
        val read = inputs(root).filter { it.exists() }
        if (output.exists() && read.any { it.isSameFileAs(output) }) {
            throw FileSystemException("$output", null, "it is read for this contract; write to another file")
        }
    }

    /** Returns what each pattern of [include] matches, in the order of the patterns; a non-text pattern is skipped. */
    private fun matches(
        root: Path,
        include: JsonNode,
    ): List<Match> {
        val base = root.toAbsolutePath().normalize().parent
        val self = root.toAbsolutePath().normalize()
        // A pattern that is no text is RIALTO-K002 where the include is checked; a build may ask before that.
        return include.values().mapNotNull { it.textOrNull() }.map { pattern ->
            try {
                // A fragment lies below the root's directory, and is never the root itself.
                val files = Glob.below(base, pattern).filter { it != self }
                Match(files.map { relativePath(base, it) })
            } catch (e: IOException) {
                Match(files = emptyList(), problem = "cannot be read: ${e.message}")
            }
        }
    }

    /**
     * The [files] that one pattern of `include` matches, relative to the directory of the root.
     *
     * [problem] says why a pattern has no files; it is only used when [files] is empty.
     */
    private class Match(
        val files: List<String>,
        val problem: String = "matches no file",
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

    /** Returns the fragments of [matches] in reading order: sorted by relative path, each file once. */
    private fun inReadingOrder(
        root: Path,
        matches: List<Match>,
    ): List<Path> {
        val base = root.toAbsolutePath().normalize().parent
        return matches
            .flatMap { it.files }
            .distinct()
            .sortedWith(codePointOrder)
            .map { base.resolve(it) }
    }

    /**
     * The root with the fragments merged into it, in the order they are added.
     *
     * Each fragment is checked on its own first (version, root-only keys, fragment schema). Then its named elements
     * join their section, its `mappings` are appended, and any other section may come from one file only. [owner]
     * remembers who declared what, so a name declared twice is reported with the file of its first declaration.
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
         * Merges the fragment [file] into the bundle.
         *
         * A fragment that cannot be read, or has another version than the root, a root-only key or a schema error,
         * adds nothing. An element whose name was declared before is left out, and the rest is merged.
         */
        fun add(file: Path) {
            val fragment =
                when (val read = LocatedDocument.readMapping(file)) {
                    is Outcome.Nok -> {
                        read.diagnostics.forEach { collected.add(it) }
                        return
                    }
                    is Outcome.Ok -> {
                        read.value
                    }
                }

            val version = fragment.root.path(ContractKeys.RIALTO).asString("")
            val expected = root.root.path(ContractKeys.RIALTO).asString("")
            if (version != expected) {
                collected.error(
                    code = Code.UNSUPPORTED_VERSION,
                    message = "Fragment has format '$version', the root '$expected'",
                    location = fragment.locate("/${ContractKeys.RIALTO}"),
                )
                return
            }

            val misplaced =
                fragment.root
                    .propertyNames()
                    .asSequence()
                    .filter { it in rootOnly }
                    .toList()

            misplaced.forEach { key ->
                collected.error(
                    code = Code.FRAGMENT_ROOT_KEY,
                    message = "'$key' belongs in the root, not in a fragment",
                    location = fragment.locate("/${JsonPointer.segment(key)}"),
                )
            }

            if (misplaced.isNotEmpty()) {
                return
            }

            val invalid = ContractSchema.check(ContractSchema.fragment, fragment.root, fragment)
            invalid.forEach { collected.add(it) }
            if (invalid.isNotEmpty()) {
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

        fun document(): LocatedDocument = LocatedDocument(root.file, merged, positions)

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
                copy(fragment, pointer, pointer)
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
                copy(fragment, "/${ContractKeys.MAPPINGS}/$index", "/${ContractKeys.MAPPINGS}/${mappings.size()}")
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
            copy(fragment, pointer, pointer)
        }

        /** Returns [file] relative to the root's directory, as a contract author reads it. */
        private fun relative(file: Path): String = relativePath(root.file.toAbsolutePath().parent, file)

        /** Copies the positions of [from] and everything below it in [fragment] to [to] in the bundle. */
        private fun copy(
            fragment: LocatedDocument,
            from: String,
            to: String,
        ) {
            fragment.positions.forEach { (pointer, position) ->
                if (pointer == from || pointer.startsWith("$from/")) {
                    positions[to + pointer.removePrefix(from)] = position
                }
            }
        }
    }
}
