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
import dev.buijs.rialto.export.Derived
import dev.buijs.rialto.export.Dialect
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
 * This is code-first authoring, see docs/annotations.md. A project may mix both languages: a Java class may name a
 * Kotlin one, and the other way around. The annotations describe the domain: the `types` and the `shapes` (domain
 * profile). The exporter merges them into a base contract that holds the rest, such as `sources` and `mappings` (mixed
 * authoring).
 *
 * The annotations are read from the source text, so the annotated code need not compile first and the annotations
 * never need to be on the classpath. The exported contract is validated like any other (C8.1): a mapping in the base
 * that does not fit the exported types is reported as it would be in a contract written by hand.
 */
public object ContractExporter {
    /** The `info` of an exported contract without a base. */
    private val DEFAULT_INFO = ContractInfo(name = "exported", version = "0.1.0")

    /** The extensions of the sources: Kotlin and Java. */
    private val EXTENSIONS = setOf("kt", "java")

    /** The suffix of the file name of a contract, such as `.rialto.yaml`; it may be empty. */
    internal val CONTRACT_SUFFIX = Regex("""(\.rialto)?(\.(yaml|yml|json))?$""")

    /** The guide to the annotations, with every form of the sources that the exporter reads. */
    private const val DOCS = "docs/annotations.md"

    /**
     * Exports the annotated classes in [sources] into [base], validates the result and writes it to [output].
     *
     * [sources] are files, or directories with `.kt` and `.java` files. [output] is JSON when its name ends in `.json`
     * and YAML otherwise. Next to it, the type index names the class of each exported type and shape ([typeIndexOf]).
     * A result with errors never replaces [output] or its type index. When the annotations, the base or its remote
     * sources have errors, nothing is written. When the result fails its validation, it is left next to [output] as
     * `<name>.rejected.…`, the file the findings point into.
     *
     * @param base a contract with what the annotations do not describe, in one file or several (K5). It is kept as
     *   it is written, extension keys at every depth included (K1.8), but for its local source paths, which are
     *   rewritten to stay correct from the directory of [output]. A remote source of it that its lock does not pin
     *   yet is pinned there, in the lock of the base, before anything is written: that lock is the one to commit,
     *   and the lock of [output] is a copy of it (K4)
     * @param remote how the remote sources of [base] are read
     * @return [Outcome.Ok] with the exported contract, or [Outcome.Nok] with the findings: of the base, of the
     *   annotations (`RIALTO-E`), of the remote sources of the base, or of the validation of the result
     * @throws java.io.IOException when [output] or its directory cannot be written, or [output] is [base] or a file it
     *   is made of. That is not a finding about the contract, so it is not part of the outcome.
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
        findings += ContractValidator.validate(rejected, mode, remote.access).diagnostics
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
     * Returns where the contract for [output] is written until it is valid: `contract.rejected.rialto.yaml` for
     * `contract.rialto.yaml`.
     *
     * It sits next to [output] because its source paths are relative. With errors it stays, as the findings point at
     * its lines; the next export that succeeds removes it.
     */
    private fun rejectedOf(output: Path): Path =
        output.resolveSibling(output.name.replaceFirst(CONTRACT_SUFFIX, ".rejected$0"))

    /**
     * Returns where the type index of the contract [output] is written: `contract.jvm.json` next to
     * `contract.rialto.yaml`. It holds, per type and shape that the annotations export, the class that declares it, and
     * per enum member its constant (docs/annotations.md, "The type index").
     */
    public fun typeIndexOf(output: Path): Path = TypeIndex.of(output)

    /**
     * Builds the contract of the annotated classes in [sources], merged into [base], without writing anything.
     *
     * A directory of [sources] that does not exist is a warning (`RIALTO-E005`), as a project may name the directories
     * of both languages and have only one; a `.kt` or `.java` file that does not exist cannot be read, which is an
     * error. When any source cannot be read, nothing is exported.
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
                hint = hint(it.reason, Dialect.of(it.language).language),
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
        val check = Derived.Check(merged, diagnostics)
        scan.derived.forEach(check::check)

        return Outcome.of(Built(merged, scan.typeClasses, scan.shapeClasses), diagnostics.all)
    }

    /** The contract [build] exported, with the class of each type and shape that the annotations exported. */
    internal class Built(
        val contract: Contract,
        val typeClasses: Map<String, IndexedClass>,
        val shapeClasses: Map<String, IndexedClass>,
    )

    /**
     * One section of the base and what the annotations add to it.
     *
     * @property location where the class of an exported name is declared
     */
    private class Section<T>(
        val name: String,
        val declared: Map<String, T>,
        val exported: Map<String, T>,
        val location: (String) -> Location,
    )

    /**
     * Returns the entries of the base and the exported ones together.
     *
     * A name in both is reported as `RIALTO-E002` at the class; the exported entry then takes its place.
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
     * Reads the model of [base] with its document, or null without a base.
     *
     * The base is only held against the JSON Schema here; the rest is judged once the export has completed it.
     */
    private fun readBase(base: Path?): Outcome<ReadContract?> =
        base?.let(ContractValidator::readModel) ?: Outcome.Ok(null)

    /**
     * Returns every `.kt` and `.java` file of [sources] once, sorted by path.
     *
     * The paths sort as text with `/` between the names, so the same sources export the same contract on every
     * platform: a `Path` sorts by its file system, which on Windows tells no capital from a small letter. Sources that
     * overlap, such as a directory and a file in it, give that file once. A file that does not exist is kept, so that
     * reading it reports it.
     */
    private fun sourceFiles(sources: List<Path>): List<Path> =
        sources
            .flatMap { root -> if (root.isDirectory()) root.walk().toList() else listOf(root) }
            .filter { it.extension in EXTENSIONS }
            .map { it.toAbsolutePath().normalize() }
            .distinct()
            .sortedBy { it.invariantSeparatorsPathString }

    /** Keeps each local source path pointing at the same file when [output] is written elsewhere than [base]. */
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
     * The export has completed the pins of the base by then, so the output reads the same documents as the base instead
     * of pinning whatever is current. The lock of [output] names [output] (K4.7). What a lock next to [output] held
     * before, from an earlier export, is replaced; without a base or without pins, it is removed. When [output] shares
     * its lock with [base] and there are pins, that is `RIALTO-K010`, as one lock pins the sources of one contract.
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

    /** Reports that the [lock] of the output cannot be written, for [reason] (`RIALTO-K010`). */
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
