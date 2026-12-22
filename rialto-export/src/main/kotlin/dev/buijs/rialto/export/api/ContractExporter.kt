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

package dev.buijs.rialto.export.api

import dev.buijs.rialto.core.api.ContractFiles
import dev.buijs.rialto.core.api.ContractValidator
import dev.buijs.rialto.core.api.ContractWriter
import dev.buijs.rialto.core.api.ReadContract
import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.diagnostics.Diagnostic
import dev.buijs.rialto.core.api.diagnostics.Location
import dev.buijs.rialto.core.api.diagnostics.Outcome
import dev.buijs.rialto.core.api.diagnostics.Severity
import dev.buijs.rialto.core.api.diagnostics.hasErrors
import dev.buijs.rialto.core.api.index.TypeIndex
import dev.buijs.rialto.core.api.index.TypeIndex.IndexedClass
import dev.buijs.rialto.core.api.lock.RialtoLock
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.ContractInfo
import dev.buijs.rialto.core.api.sources.RemoteMode
import dev.buijs.rialto.core.api.sources.RemoteSources
import dev.buijs.rialto.export.Dialect
import dev.buijs.rialto.export.ExportDerived
import dev.buijs.rialto.export.ExportDiagnostics
import dev.buijs.rialto.export.ExportDocument
import dev.buijs.rialto.export.ExportScan
import dev.buijs.rialto.export.jvmsource.Sources
import dev.buijs.rialto.export.jvmsource.UnreadableSource
import dev.buijs.rialto.io.api.osMessage
import dev.buijs.rialto.io.api.relocatedPath
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.deleteIfExists
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.notExists
import kotlin.io.path.walk

/**
 * Exports a contract from Kotlin and Java sources annotated with `dev.buijs.rialto.annotations`.
 *
 * This is code-first authoring, see docs/annotations.md.
 *
 * **Languages.** A project may mix Kotlin and Java. Classes of one language may refer to classes of the other.
 *
 * **Base contract.** The annotations describe only the domain, which is the `types` and the `shapes` (domain profile).
 * A base contract holds the rest, such as `sources` and `mappings`. The exporter merges the two (mixed authoring).
 *
 * **Source text.** The exporter reads the annotations from the source text. The annotated code therefore does not have
 * to compile first, and the annotations do not have to be on the classpath.
 *
 * **Validation.** The exported contract is validated like any other (C8.1). For example, a mapping in the base that
 * does not fit the exported types is reported, as in a contract written by hand.
 */
public object ContractExporter {
    /** The `info` of an exported contract without a base. */
    private val DEFAULT_INFO = ContractInfo(name = "exported", version = "0.1.0")

    /** The file extensions of Kotlin and Java sources. */
    private val EXTENSIONS = setOf("kt", "java")

    /** Matches the suffix of the file name of a contract, such as `.rialto.yaml`. The suffix may be empty. */
    internal val CONTRACT_SUFFIX = Regex("""(\.rialto)?(\.(yaml|yml|json))?$""")

    /** The guide to the annotations, which describes every form of source that the exporter reads. */
    private const val DOCS = "docs/annotations.md"

    /**
     * Exports the annotated classes in [sources] into [base], validates the result and writes it to [output].
     *
     * **Output.** The contract is written as JSON when the name of [output] ends in `.json`, and as YAML otherwise. The
     * type index is written next to it, and names the class of each exported type and shape ([typeIndexOf]).
     *
     * **Errors.** A result with errors never replaces [output] or its type index. When the annotations, the base or its
     * remote sources have errors, no contract is written at all. A result that fails its validation is kept next to
     * [output] as `<name>.rejected.…`.
     *
     * **Findings.** A finding about an exported type or shape points at its class or property in the sources. Any other
     * finding of the validation points at the rejected file.
     *
     * **Base.** The base is kept as it is written, including extension keys at every depth (K1.8). Only its local
     * source paths are rewritten, so that they stay correct from the directory of [output].
     *
     * **Lock.** A remote source that the lock of [base] does not pin yet is pinned there before any contract is
     * written. That lock is the one to commit, and the lock of [output] is a copy of it (K4).
     *
     * @param sources files, or directories with `.kt` and `.java` files
     * @param base a contract with everything the annotations do not describe, in one file or several (K5)
     * @param remote how the remote sources of [base] are read
     * @return [Outcome.Ok] with the exported contract, or [Outcome.Nok] with the findings. These come from the base,
     *   its remote sources, the annotations (`RIALTO-E`) or the validation of the result.
     * @throws java.io.IOException when [output] or its directory cannot be written, or when [output] or its rejected
     *   file is a file that [base] is read from
     */
    public fun export(
        sources: List<Path>,
        base: Path?,
        output: Path,
        remote: RemoteReads = RemoteReads(),
    ): Outcome<Contract> {
        val read =
            when (val read = readBase(base)) {
                is Outcome.Nok -> return read
                is Outcome.Ok -> read.value
            }

        val rejected = rejectedOf(output)
        base?.let { root -> listOf(output, rejected).forEach { ContractFiles.refuseInput(root, it) } }
        val built =
            when (val built = build(sources, read?.contract)) {
                is Outcome.Nok -> return built
                is Outcome.Ok -> built
            }

        val exported = relocateSources(built.value.contract, base, output)

        // The pins of the base first: without them the output would pin whatever a source holds at each export.
        val findings = built.diagnostics.toMutableList()
        val pinned = base?.let { RemoteSources.pin(it, remote.mode, remote.access) }
        if (pinned is Outcome.Nok) {
            return Outcome.Nok(findings + pinned.diagnostics)
        }

        // Validated in a file of its own, so a contract with errors never takes the place of the output.
        val document = ExportDocument.of(exported, read?.document)
        ContractWriter.write(document, rejected)
        findings += copyLock(base, rejected)

        // The sources are read by now, and the contract reads what the base pins: an update is not done twice.
        val mode = if (remote.mode == RemoteMode.UPDATE) RemoteMode.LOCKED else remote.mode
        findings +=
            ContractValidator
                .validate(
                    rejected,
                    mode,
                    remote.access,
                ).diagnostics
                .map { atSource(it, built.value) }
        RialtoLock.of(rejected).file.deleteIfExists()
        if (findings.hasErrors()) {
            return Outcome.Nok(findings)
        }

        rejected.deleteIfExists()
        findings += copyLock(base, output)
        if (!findings.hasErrors()) {
            // The index first: each file is written atomically, the two together are not. A failure in between leaves
            // a newer index next to the contract before it, which names classes it does not have, rather than a
            // contract with types the index lacks.
            TypeIndex(built.value.typeClasses, built.value.shapeClasses).write(typeIndexOf(output))
            ContractWriter.write(document, output)
        }

        return Outcome.of(exported, findings)
    }

    /**
     * Returns the file that holds the contract for [output] until it is valid.
     *
     * For example: `contract.rejected.rialto.yaml` for `contract.rialto.yaml`.
     *
     * The file is next to [output], because the source paths in it are relative. It stays when the contract has errors,
     * because findings may point at its lines. The next successful export removes it.
     */
    private fun rejectedOf(output: Path): Path =
        output.resolveSibling(output.name.replaceFirst(CONTRACT_SUFFIX, ".rejected$0"))

    /**
     * Returns the file of the type index of the contract [output].
     *
     * For example: `contract.jvm.json` next to `contract.rialto.yaml`.
     *
     * The type index holds the class that declares each exported type and shape, and the constant of each enum member
     * (docs/annotations.md, "The type index").
     */
    public fun typeIndexOf(output: Path): Path = TypeIndex.of(output)

    /**
     * Builds the contract of the annotated classes in [sources], merged into [base], without writing anything.
     *
     * A missing directory in [sources] is a warning (`RIALTO-E005`). A project may list the directories of both
     * languages and have only one of them.
     *
     * A missing `.kt` or `.java` file is an error, like any source that cannot be read. Nothing is exported when there
     * is such a source.
     */
    internal fun build(
        sources: List<Path>,
        base: Contract?,
    ): Outcome<Built> {
        val diagnostics = ExportDiagnostics()
        sources.filter { it.notExists() && it.extension !in EXTENSIONS }.forEach {
            diagnostics.warning(
                code = Code.UNREADABLE_SOURCE,
                message = "The source directory $it does not exist, so it adds no sources",
                location = Location(it),
                hint = "Give a directory that exists, or leave it out",
            )
        }

        val read = Sources(sourceFiles(sources))
        read.unreadable.forEach {
            diagnostics.error(
                code = Code.UNREADABLE_SOURCE,
                message = it.message,
                location = Location(it.path, it.line),
                hint = it.hint ?: hint(it.reason, Dialect.of(it.language).language),
            )
        }

        // Without every declaration, the rest would report types as unknown that are only unread.
        if (read.unreadable.isNotEmpty()) {
            return Outcome.Nok(diagnostics.all)
        }

        val scan = ExportScan(read.files, base?.types.orEmpty(), diagnostics)
        scan.run()
        val contract =
            base ?: Contract(
                rialto = ContractValidator.SUPPORTED_VERSION,
                info = DEFAULT_INFO,
            )

        val merged =
            contract.copy(
                types = merge(Section("types", contract.types, scan.types, scan::typeLocation), diagnostics),
                shapes = merge(Section("shapes", contract.shapes, scan.shapes, scan::shapeLocation), diagnostics),
            )

        // A shape or projection takes the types of its source, which may be of the base: held against the whole.
        val check = ExportDerived.Check(merged, diagnostics)
        scan.derived.forEach(check::check)

        return Outcome.of(Built(merged, scan.typeClasses, scan.shapeClasses, scan::sourceOf), diagnostics.all)
    }

    /**
     * Returns [finding] with the location of the class or property that exports the element it points at.
     *
     * The [finding] comes from the validation of the export. It is returned unchanged when it is about an element of
     * the base.
     */
    private fun atSource(
        finding: Diagnostic,
        built: Built,
    ): Diagnostic {
        val source = built.sourceOf(finding.location.pointer)
        return source?.let { finding.copy(location = it) } ?: finding
    }

    /**
     * The contract that [build] exported, with the class of each type and shape that comes from the annotations.
     *
     * @property sourceOf returns the location in the sources that declares the target of a JSON Pointer, see
     *   [ExportScan.sourceOf]
     */
    internal class Built(
        val contract: Contract,
        val typeClasses: Map<String, IndexedClass>,
        val shapeClasses: Map<String, IndexedClass>,
        val sourceOf: (String) -> Location?,
    )

    /**
     * One section of the base, with the entries that the annotations add to it.
     *
     * @property location returns the location of the class that exports a name
     */
    private class Section<T>(
        val name: String,
        val declared: Map<String, T>,
        val exported: Map<String, T>,
        val location: (String) -> Location,
    )

    /**
     * Returns the entries of the base together with the exported entries.
     *
     * A name that is in both is reported as `RIALTO-E002` at the class. The exported entry then replaces the one of the
     * base.
     */
    private fun <T> merge(
        section: Section<T>,
        diagnostics: ExportDiagnostics,
    ): Map<String, T> {
        section.exported.keys.filter { it in section.declared }.forEach { name ->
            diagnostics.error(
                code = Code.EXPORT_CONFLICT,
                message = "'$name' is exported from code and declared under ${section.name} in the base contract",
                location = section.location(name),
            )
        }

        return section.declared + section.exported
    }

    /** Returns the hint for a source in [language] that cannot be read for [reason]. */
    private fun hint(
        reason: UnreadableSource.Reason,
        language: String,
    ): String =
        when (reason) {
            UnreadableSource.Reason.ACCESS -> "Give a source that exists and may be read"
            UnreadableSource.Reason.ENCODING -> "Save it as UTF-8, which $language reads by default"
            UnreadableSource.Reason.SYNTAX -> "Write it as the $language of $DOCS: every form there is read"
            UnreadableSource.Reason.DEPTH -> "Nest its expressions, types and declarations less deeply"
        }

    /**
     * Reads the model and the document of [base], or returns null when there is no base.
     *
     * Only the structure is checked here, which is the format version and the JSON Schema. The other checks run after
     * the export has completed the contract.
     */
    private fun readBase(base: Path?): Outcome<ReadContract?> =
        base?.let(ContractValidator::readModel) ?: Outcome.Ok(null)

    /**
     * Returns every `.kt` and `.java` file of [sources] once, sorted by path.
     *
     * **Order.** The paths are sorted as text with `/` between the names, so the same sources export the same contract
     * on every platform. Sorting by `Path` would depend on the file system. Windows, for example, ignores the
     * difference between capital and small letters.
     *
     * **Overlap.** A file that is listed twice is returned once, such as a file in a directory that is listed too.
     *
     * **Missing files.** A file that does not exist is kept, so that reading it reports it.
     */
    private fun sourceFiles(sources: List<Path>): List<Path> =
        sources
            .flatMap { root -> if (root.isDirectory()) root.walk().toList() else listOf(root) }
            .filter { it.extension in EXTENSIONS }
            .map { it.toAbsolutePath().normalize() }
            .distinct()
            .sortedBy { it.invariantSeparatorsPathString }

    /**
     * Returns [contract] with local source paths that point at the same files from the directory of [output].
     *
     * The paths of [contract] are relative to [base]. Without a base, [contract] is returned unchanged.
     */
    private fun relocateSources(
        contract: Contract,
        base: Path?,
        output: Path,
    ): Contract {
        if (base == null) {
            return contract
        }

        val from = base.toAbsolutePath().parent
        val to = output.toAbsolutePath().parent
        return contract.copy(
            sources =
                contract.sources.mapValues { (_, source) ->
                    if (RemoteSources.isRemote(source.path)) {
                        source
                    } else {
                        source.copy(path = relocatedPath(source.path, from, to))
                    }
                },
        )
    }

    /**
     * Copies the pins of the remote sources of [base] into the lock of [output] (K4).
     *
     * **Pins.** The lock of the base is complete at this point. With a copy of its pins, the output reads the same
     * documents as the base, and not whatever is current.
     *
     * **Existing lock.** The copy replaces the lock of an earlier export. That lock is removed when there is no base or
     * no pins. The new lock names [output] as its contract (K4.7).
     *
     * **Errors.** A lock that cannot be written is `RIALTO-K010`, such as one that belongs to another contract. The
     * same applies when [output] shares its lock with [base] and there are pins, because one lock pins the sources of
     * one contract.
     */
    private fun copyLock(
        base: Path?,
        output: Path,
    ): List<Diagnostic> {
        val to = RialtoLock.of(output)
        val from = base?.let { RialtoLock.of(it) }
        // The lock of the base reads: the export has just read it for its pins.
        val pins = from?.read() ?: RialtoLock.Content()
        if (from?.file == to.file) {
            // One lock pins the sources of one contract (K4.7); without pins neither needs a lock.
            val shared = lockFinding(to, "it is the lock of the base")
            return if (pins.sources.isEmpty()) emptyList() else listOf(shared)
        }

        return try {
            to.replace(pins)
            emptyList()
        } catch (e: IOException) {
            listOf(lockFinding(to, osMessage(e)))
        }
    }

    /** Returns the finding that the [lock] of the output cannot be written because of [reason] (`RIALTO-K010`). */
    private fun lockFinding(
        lock: RialtoLock,
        reason: String,
    ): Diagnostic =
        Diagnostic(
            severity = Severity.ERROR,
            code = Code.LOCK_UNUSABLE,
            message = "The lock of the output cannot be written: $reason",
            location = Location(lock.file),
        )
}
