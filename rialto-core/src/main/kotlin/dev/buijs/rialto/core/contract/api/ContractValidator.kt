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

import dev.buijs.rialto.core.contract.api.ContractValidator.model
import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import dev.buijs.rialto.core.diagnostics.api.Outcome
import dev.buijs.rialto.core.diagnostics.api.Severity
import dev.buijs.rialto.core.diagnostics.api.hasErrors
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.profiles.domain.DomainChecks
import dev.buijs.rialto.core.profiles.format.FormatChecks
import dev.buijs.rialto.core.profiles.mapping.MappingChecks
import dev.buijs.rialto.core.profiles.rest.RestChecks
import dev.buijs.rialto.core.schema.ContractSchema
import dev.buijs.rialto.core.sources.api.RemoteAccess
import dev.buijs.rialto.core.sources.api.RemoteMode
import dev.buijs.rialto.core.sources.api.Sources
import dev.buijs.rialto.core.utilities.JsonPointer
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractChecks
import tools.jackson.core.JacksonException
import tools.jackson.module.kotlin.treeToValue
import java.nio.file.Path

/**
 * A contract that passed validation, with its document and its loaded sources.
 *
 * This is the input of later slices, such as the generators and `diff`. [ContractValidator.validate] only returns it
 * inside an [Outcome.Ok], so they can rely on a valid contract. They also do not have to read the document or load the
 * sources again.
 *
 * Only rialto-core can create one, so that a contract that was not validated cannot pass for a valid one.
 *
 * @property contract the model
 * @property document the bundled form that the model was mapped from, used to point at a file and line
 * @property sources the loaded OpenAPI, AsyncAPI, JSON Schema and SQL sources of the contract
 */
public class ValidContract internal constructor(
    public val contract: Contract,
    public val document: LocatedDocument,
    public val sources: Sources,
)

/**
 * A contract of which only the structure was checked, see [ContractValidator.readModel].
 *
 * The contract may be invalid or incomplete.
 *
 * @property contract the model
 * @property document the bundled form that the model was mapped from. It also holds the extension keys below the top
 *   level, which the model leaves out (K1.8).
 */
public class ReadContract(
    public val contract: Contract,
    public val document: LocatedDocument,
)

/**
 * Loads and validates a contract. This is the entry point of the library.
 *
 * `rialto validate` and the Gradle task `rialtoValidate` are thin wrappers around [validate].
 *
 * **Steps.** Every step relies on what the earlier steps guarantee, so they run in this order:
 * 1. Read the file, or the bundled form of a contract over several files ([ContractFiles], K5).
 * 2. Check the format version, so that a contract of another version is not judged by this schema (K1.1).
 * 3. Check the JSON Schema, so that the document has the structure that the model expects (K1.7).
 * 4. Map the document onto the [Contract] model ([model]).
 * 5. Load the OpenAPI, AsyncAPI, JSON Schema and SQL sources, both local and remote ([Sources], K1.9, K4).
 * 6. Check the references, names, sources and type expressions ([FormatChecks], K1.2, K1.3, K1.12 to K1.14, K2.12).
 * 7. Run the [checks] of each profile, but only when step 6 found no error, because they rely on every reference
 *    resolving. A profile that reads the sources ([ContractChecks.needsSources]) is skipped when step 5 found an error.
 * 8. Update the lock of the contract, but only when no step found an error (K4.5).
 *
 * **Errors.** An error in steps 1 to 4 ends the run. A source that fails to load in step 5 does not, so the author also
 * sees the mistakes that steps 6 and 7 find.
 *
 * **Result.** Every finding is a [Diagnostic] with the file and line it is about. [validate] returns the findings in an
 * [Outcome] and does not throw on an invalid contract.
 */
public object ContractValidator {
    /** The only version of the contract format that this tooling reads, as written under the `rialto` key. */
    public const val SUPPORTED_VERSION: String = ContractSchema.VERSION

    /**
     * The checks of the profiles, in the order they run.
     *
     * Each profile adds its own set. A new rule belongs in a [ContractChecks], not in [validate].
     *
     * The sets run after [FormatChecks], and only when those checks found no error. A profile rule can therefore look
     * up every name it meets. A set that reads the sources is skipped when a source failed to load.
     */
    private val checks: List<ContractChecks> =
        listOf(
            DomainChecks,
            MappingChecks,
            RestChecks,
        )

    /**
     * Validates the contract at [file].
     *
     * For a contract over several files, [file] is the root. The run may write the lock of the contract, for example
     * when it pins a new remote source.
     *
     * @param remote how remote sources are read. A normal run uses [RemoteMode.LOCKED] and `--offline` uses
     *   [RemoteMode.OFFLINE].
     * @param access how remote sources are fetched, and how long a run waits for the lock of the contract
     * @return [Outcome.Ok] with the valid contract and any warnings, or [Outcome.Nok] with every finding. The findings
     *   are in the order in which the steps made them.
     * @throws InterruptedException when the thread is interrupted while it waits for a remote source or for the lock
     */
    public fun validate(
        file: Path,
        remote: RemoteMode = RemoteMode.LOCKED,
        access: RemoteAccess = RemoteAccess(),
    ): Outcome<ValidContract> {
        val findings = mutableListOf<Diagnostic>()

        // 1. The bundled form of a contract over several files (K5); a single file is read as it is.
        val document =
            when (val read = ContractFiles.read(file)) {
                is Outcome.Nok -> {
                    return read
                }
                is Outcome.Ok -> {
                    findings += read.diagnostics
                    read.value
                }
            }

        // 2 and 3. The format version, then the JSON Schema of that version.
        val invalid = ContractSchema.checkContract(document)
        if (invalid.isNotEmpty()) {
            return Outcome.Nok(findings + invalid)
        }

        // 4. The model.
        val contract =
            when (val modelled = model(document)) {
                is Outcome.Nok -> {
                    return Outcome.Nok(findings + modelled.diagnostics)
                }
                is Outcome.Ok -> {
                    findings += modelled.diagnostics
                    modelled.value
                }
            }

        // 5. The sources. One that cannot be loaded is a finding, but the checks that do not read the sources still
        // run, so the author sees every other mistake in the same run.
        val opened = Sources.open(contract, document, remote, access)
        val sources = opened.sources
        findings += sources.diagnostics

        // 6 and 7. The checks over the model: the format's, then, when those pass, each profile's.
        val context = CheckContext(contract, document, sources)
        FormatChecks.run(context)
        if (!context.diagnostics.hasErrors()) {
            val sourcesLoaded = !sources.diagnostics.hasErrors()
            checks.filter { sourcesLoaded || !it.needsSources }.forEach { it.run(context) }
        }

        findings += context.diagnostics

        // 8. The lock, once every check has run: a run with any error writes nothing to it (K4.5).
        findings += opened.finish(findings.hasErrors())
        return Outcome.of(ValidContract(contract, document, sources), findings)
    }

    /**
     * Validates the contract at [root] and writes its bundled form to [output] when it is valid.
     *
     * The contract is validated in the same way as in [validate]. When it has an error, nothing is written, so a
     * published contract is never one that the next reader rejects.
     *
     * The contract is read only once, so what is written is what was validated. The output has the form that
     * [ContractFiles.bundle] describes. Its lock pins the same remote sources as the lock of [root], so both read the
     * same documents.
     *
     * @return [Outcome.Ok] with [output] when the file was written, otherwise [Outcome.Nok]. Both hold every finding.
     * @throws java.io.IOException when [output] cannot be written, see [ContractFiles.bundle]
     */
    public fun bundle(
        root: Path,
        output: Path,
        remote: RemoteMode = RemoteMode.LOCKED,
        access: RemoteAccess = RemoteAccess(),
    ): Outcome<Path> =
        when (val validated = validate(root, remote, access)) {
            is Outcome.Nok -> {
                validated
            }
            is Outcome.Ok -> {
                val findings = ContractFiles.write(root, validated.value.document, output)
                Outcome.of(output, validated.diagnostics + findings)
            }
        }

    /**
     * Reads the contract at [file] and checks only its structure.
     *
     * The contract may consist of several files (K5). Its format version and JSON Schema are checked (K1.1, K1.7). The
     * sources are not loaded, and the checks of the format and the profiles do not run.
     *
     * Use this for a contract that is not complete on its own, such as the base of an export. That contract is
     * validated later, when the exported types complete it (C8.1).
     *
     * @return [Outcome.Ok] with the model and its document, or [Outcome.Nok] with the findings of reading, the schema
     *   or the model. Warnings from reading are not returned with an [Outcome.Ok].
     */
    public fun readModel(file: Path): Outcome<ReadContract> {
        val document =
            when (val read = ContractFiles.read(file)) {
                is Outcome.Nok -> return read
                is Outcome.Ok -> read.value
            }

        val invalid = ContractSchema.checkContract(document)
        return if (invalid.isEmpty()) model(document) { ReadContract(it, document) } else Outcome.Nok(invalid)
    }

    /**
     * Maps a document that is valid against the JSON Schema onto the contract model.
     *
     * Such a document should always fit the model. If it does not, the schema and the model disagree. The result is
     * then [Outcome.Nok] with a `RIALTO-K002` at the element that the model rejects, so the caller gets a finding
     * instead of a crash.
     */
    internal fun model(document: LocatedDocument): Outcome<Contract> = model(document) { it }

    /** Maps [document] onto the model like the other [model], and returns what [wrap] makes of the result. */
    private fun <T> model(
        document: LocatedDocument,
        wrap: (Contract) -> T,
    ): Outcome<T> =
        try {
            Outcome.Ok(wrap(ContractMapper.json.treeToValue<Contract>(document.root)))
        } catch (e: JacksonException) {
            // Jackson wraps every failure of a creator too, so this is the only exception mapping throws.
            Outcome.Nok(listOf(misfit(e, document)))
        }
}

/**
 * Returns the `RIALTO-K002` finding for a document that the model rejects.
 *
 * Some types read their own node, through a delegating creator. When such a type fails, a cause of [e] holds the rest
 * of the path. The location therefore combines the paths of all causes, and the message is that of the deepest cause.
 */
private fun misfit(
    e: JacksonException,
    document: LocatedDocument,
): Diagnostic {
    val causes =
        generateSequence<Throwable>(e) { it.cause }
            .filterIsInstance<JacksonException>()
            .toList()

    // The root is always a mapping, so Jackson fails at a key or element: the path is never empty.
    val path = causes.flatMap { it.path }.map { (it.propertyName ?: it.index).toString() }

    val message =
        "the contract passes the JSON Schema but does not fit the contract model at /${path.joinToString("/")}: " +
            causes.last().originalMessage
    val pointer = JsonPointer.of(path)

    return Diagnostic(Severity.ERROR, Code.SCHEMA, message, document.locate(pointer))
}
