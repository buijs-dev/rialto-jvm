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

package dev.buijs.rialto.export

import dev.buijs.rialto.core.diagnostics.Code
import dev.buijs.rialto.core.diagnostics.Diagnostic
import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.diagnostics.Location
import dev.buijs.rialto.core.diagnostics.Outcome
import dev.buijs.rialto.core.diagnostics.Severity
import dev.buijs.rialto.core.files.ContractWriter
import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Info
import dev.buijs.rialto.core.sources.RemoteAccess
import dev.buijs.rialto.core.sources.RemoteMode
import dev.buijs.rialto.core.sources.RemoteSources
import dev.buijs.rialto.core.sources.RialtoLock
import dev.buijs.rialto.core.utilities.osMessage
import dev.buijs.rialto.core.utilities.relocatedPath
import dev.buijs.rialto.core.validation.ContractValidator
import dev.buijs.rialto.core.validation.ReadContract
import dev.buijs.rialto.export.jvmsource.Sources
import dev.buijs.rialto.export.jvmsource.UnreadableSource
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.notExists
import kotlin.io.path.walk

/**
 * Exports a contract from Kotlin and Java sources annotated with `dev.buijs.rialto.annotations` (code-first
 * authoring, see docs/annotations.md). A project may mix both: a Java class may name a Kotlin one, and the other way
 * around.
 *
 * The annotations describe the domain: the `types` and the `shapes` (domain profile). The exporter merges them
 * into a base contract that holds the rest, such as `sources` and `mappings` (mixed authoring). It reads the
 * annotations from source text, so the annotated code need not compile first, and the annotations never need to be
 * on the classpath. The exported contract is validated like any other (C8.1): a mapping in the base that does not
 * fit the exported types is reported as it would be in a contract written by hand.
 */
object ContractExporter {
    /** The `info` of an exported contract without a base. */
    private val DEFAULT_INFO = Info(name = "exported", version = "0.1.0")

    /** The extensions of the sources: Kotlin and Java. */
    private val EXTENSIONS = setOf("kt", "java")

    /** The guide to the annotations, with every form of the sources that the exporter reads. */
    private const val DOCS = "docs/annotations.md"

    /**
     * Exports the classes in [sources] (files, or directories with `.kt` and `.java` files), merges them into [base]
     * when given, writes the result to [output] and validates it.
     *
     * @param base a contract with what the annotations do not describe, in one file or several (K5). It is kept as
     *   it is written, extension keys at every depth included (K1.8), but for its local source paths, which are
     *   rewritten to stay correct from the directory of [output]. A remote source of it that its lock does not pin
     *   yet is pinned there, in the lock of the base, before anything is written: that lock is the one to commit,
     *   and the lock of [output] is a copy of it (K4)
     * @param remote how the remote sources of [base] are read: [RemoteMode.OFFLINE] needs each of them pinned and
     *   cached, and [RemoteMode.UPDATE] pins what each holds now
     * @param access how the remote sources are reached
     * @return [Outcome.Ok] with the exported contract, or [Outcome.Nok] with every finding: of the base, of the
     *   annotations (`RIALTO-E`), of the remote sources of the base, or of the validation of [output]
     * @throws java.io.IOException when [output] or its directory cannot be written. That is not a finding about the
     *   contract, so it is not part of the outcome.
     */
    fun export(
        sources: List<Path>,
        base: Path?,
        output: Path,
        remote: RemoteMode = RemoteMode.LOCKED,
        access: RemoteAccess = RemoteAccess(),
    ): Outcome<Contract> {
        val read =
            when (val read = readBase(base)) {
                is Outcome.Nok -> return read
                is Outcome.Ok -> read.value
            }

        val built = build(sources, read?.contract)
        val exported =
            when (built) {
                is Outcome.Nok -> return built
                is Outcome.Ok -> relocateSources(built.value, base, output)
            }

        // The pins of the base first: without them the output would pin whatever a source holds at each export.
        val findings = built.diagnostics.toMutableList()
        val pinned = base?.let { RemoteSources.pin(it, remote, access) }
        if (pinned is Outcome.Nok) {
            return Outcome.Nok(findings + pinned.diagnostics)
        }

        ContractWriter.write(ExportDocument.of(exported, read?.document), output)
        findings += copyLock(base, output)

        // The sources are read by now, and the output reads what the base pins: an update is not done twice.
        val reads = if (remote == RemoteMode.UPDATE) RemoteMode.LOCKED else remote
        findings += ContractValidator.validate(output, reads, access).diagnostics
        return Outcome.of(exported, findings)
    }

    /**
     * The contract of the annotated classes in [sources], merged into [base]; nothing is written. A directory of
     * [sources] that does not exist is a warning, as a project may name the directories of both languages and have
     * one; a `.kt` or `.java` file that does not exist cannot be read, which is an error.
     */
    internal fun build(
        sources: List<Path>,
        base: Contract?,
    ): Outcome<Contract> {
        val diagnostics = Diagnostics()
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

        return Outcome.of(merged, diagnostics.all)
    }

    /** One section of the base and what the annotations add to it, with where the class of an exported name is. */
    private class Section<T>(
        val name: String,
        val declared: Map<String, T>,
        val exported: Map<String, T>,
        val location: (String) -> Location,
    )

    /** The base's entries and the exported ones; a name in both is `RIALTO-E002`, at the class. */
    private fun <T> merge(
        section: Section<T>,
        diagnostics: Diagnostics,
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

    /** What to do about a source that cannot be read for [reason], in [language]. */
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
     * The model of [base] with its document, or null without one. A base fits the JSON Schema; the rest is judged
     * after the export.
     */
    private fun readBase(base: Path?): Outcome<ReadContract?> =
        base?.let(ContractValidator::readModel) ?: Outcome.Ok(null)

    /**
     * Every `.kt` and `.java` file of [sources], each once, in the order of their paths as text, with `/` between
     * the names, so the same sources export the same contract on every platform: a `Path` sorts by its file system,
     * which on Windows tells no capital from a small letter. Sources that overlap, such as a directory and a file in
     * it, give that file once. A file that does not exist is kept: reading it reports it.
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
     * Gives the lock of [output] the pins of the remote sources of [base] (K4), which the export has completed by
     * then, so the output reads the same documents as the base instead of pinning whatever is current. The lock of
     * [output] names [output] (K4.7).
     * What a lock next to [output] held before, from an earlier export, is replaced: without a base, it is removed.
     */
    private fun copyLock(
        base: Path?,
        output: Path,
    ): List<Diagnostic> {
        val to = RialtoLock.of(output)
        val from = base?.let { RialtoLock.of(it) }
        if (from?.file == to.file) {
            return emptyList()
        }

        // The lock of the base reads: the export has just read it for its pins.
        return try {
            to.replace(from?.read() ?: RialtoLock.Content())
            emptyList()
        } catch (e: IOException) {
            listOf(lockFinding(to, "The lock of the output cannot be written: ${osMessage(e)}"))
        }
    }

    private fun lockFinding(
        lock: RialtoLock,
        message: String,
    ): Diagnostic =
        Diagnostic(
            severity = Severity.ERROR,
            code = Code.LOCK_UNUSABLE,
            message = message,
            location = Location(lock.file),
        )
}
