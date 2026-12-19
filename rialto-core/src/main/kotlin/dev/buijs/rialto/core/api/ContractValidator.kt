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

import dev.buijs.rialto.core.api.ContractValidator.model
import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.diagnostics.Diagnostic
import dev.buijs.rialto.core.api.diagnostics.Outcome
import dev.buijs.rialto.core.api.diagnostics.Severity
import dev.buijs.rialto.core.api.diagnostics.hasErrors
import dev.buijs.rialto.core.api.document.LocatedDocument
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.sources.RemoteAccess
import dev.buijs.rialto.core.api.sources.RemoteMode
import dev.buijs.rialto.core.api.sources.Sources
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.profiles.domain.DomainChecks
import dev.buijs.rialto.core.profiles.format.FormatChecks
import dev.buijs.rialto.core.profiles.mapping.MappingChecks
import dev.buijs.rialto.core.schema.ContractSchema
import dev.buijs.rialto.core.utilities.JsonPointer
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractChecks
import tools.jackson.core.JacksonException
import tools.jackson.module.kotlin.treeToValue
import java.nio.file.Path

/**
 * A contract that passed validation: the model, the document it was read from, and its loaded sources.
 *
 * This is what later slices (generators, `diff`) take as their input. [ContractValidator.validate] hands it out
 * only inside an [Outcome.Ok], so they get a contract that passed validation and do not read the document or load
 * the sources a second time.
 *
 * @property contract the model
 * @property document the bundled form the model was mapped from, to point at a file and line
 * @property sources the OpenAPI, AsyncAPI, JSON Schema and SQL sources of the contract, every one of them loaded
 */
public class ValidContract(
    public val contract: Contract,
    public val document: LocatedDocument,
    public val sources: Sources,
)

/**
 * A contract read by its structure alone, see [ContractValidator.readModel]; it may be invalid or incomplete.
 *
 * @property contract the model
 * @property document the bundled form the model was mapped from, which also holds what the model leaves out: the
 *   extension keys below the top level (K1.8)
 */
public class ReadContract(
    public val contract: Contract,
    public val document: LocatedDocument,
)

/**
 * The entry point of the library: loads and validates a contract.
 *
 * `rialto validate` and the Gradle task `rialtoValidate` are thin wrappers around [validate]; everything else in this
 * package serves one of its steps. The steps run in order, because each relies on what the earlier ones guarantee:
 * 1. read the file, or the bundled form of a contract over several files ([ContractFiles], K5);
 * 2. check the format version (K1.1), so a contract of another version is not judged by this schema;
 * 3. check the JSON Schema (K1.7), so the document has the structure the model expects;
 * 4. map the tree onto the [Contract] model ([model]);
 * 5. load the OpenAPI, AsyncAPI, JSON Schema and SQL sources ([Sources], K1.9, K4), local or remote;
 * 6. run the checks of the format over the model ([FormatChecks]): references, names, sources and type expressions
 *    (K1.2, K1.3, K1.12 to K1.14, K2.12);
 * 7. when those found no error, run the [checks] of each profile, which rely on every reference resolving; a
 *    profile that reads the sources ([ContractChecks.needsSources]) only runs when they loaded without error;
 * 8. update the lock of the contract, but only when no step found an error (K4.5).
 *
 * An error in steps 1 to 4 ends the run. A source that fails to load in step 5 does not: steps 6 and 7 still run, so
 * the author sees every other mistake in the same run. Every finding is a [Diagnostic] with the file and line it is
 * about, returned in the [Outcome]; [validate] does not throw on an invalid contract.
 */
public object ContractValidator {
    /** The one version of the contract format (the `rialto` key) this tooling reads. */
    public const val SUPPORTED_VERSION: String = ContractSchema.VERSION

    /**
     * The checks of the profiles over the contract model, in the order they run; each profile adds its own set.
     *
     * This list is the extension point of the validator: a new rule is a new [ContractChecks], not a change to
     * [validate]. The sets run after [FormatChecks] and only when those found no error, so a profile rule can look up
     * every name it meets. A set that reads the sources also needs them to have loaded without error.
     */
    internal val checks: List<ContractChecks> =
        listOf(
            DomainChecks,
            MappingChecks,
        )

    /**
     * Validates the contract at [file]: a single file, or the root of a contract over several files.
     *
     * @param remote how remote sources are read: [RemoteMode.LOCKED] for a normal run, [RemoteMode.OFFLINE] for
     *   `--offline`; a run may write the lock of the contract when it pins a new remote source
     * @param access how remote sources are fetched, and how long a run waits for the lock of the contract
     * @return [Outcome.Ok] with the valid contract and any warnings, or [Outcome.Nok] with every finding, in the
     *   order the steps made them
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
     * Writes the bundled form of the contract at [root] to [output], but only when the contract is valid.
     *
     * The contract is first validated as [validate] does, with [remote] and [access]; with any error nothing is
     * written, so what is published is never a contract that the next reader rejects. The file is written by
     * [ContractFiles.bundle].
     *
     * @return [Outcome.Ok] with [output] when the file was written, or [Outcome.Nok] with every finding
     * @throws java.io.IOException when [output] cannot be written, see [ContractFiles.bundle]
     */
    public fun bundle(
        root: Path,
        output: Path,
        remote: RemoteMode = RemoteMode.LOCKED,
        access: RemoteAccess = RemoteAccess(),
    ): Outcome<Path> =
        when (val validated = validate(root, remote, access)) {
            is Outcome.Nok -> validated
            is Outcome.Ok -> ContractFiles.bundle(root, output)
        }

    /**
     * Reads the model of the contract at [file], judged by its structure alone.
     *
     * The contract is read (K5) and its format version and JSON Schema are checked (K1.1, K1.7), but its sources are
     * not loaded and the checks of the format and the profiles do not run. This suits a contract that is not complete
     * on its own, such as the base of an export (C8.1), which is validated once the exported types complete it.
     * Warnings from reading are not returned.
     *
     * @return [Outcome.Ok] with the model and the document it was mapped from, or [Outcome.Nok] with the findings of
     *   reading, the schema or the model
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
     * Such a document should always fit the model. When it does not, that is a gap between the schema and the model;
     * the result is then an [Outcome.Nok] with a `RIALTO-K002` at the element the model rejects, so the caller gets a
     * finding instead of a crash.
     */
    internal fun model(document: LocatedDocument): Outcome<Contract> = model(document) { it }

    /** Maps [document] onto the model as the other [model] does, and returns what [wrap] makes of the result. */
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
 * Returns the `RIALTO-K002` finding for a document the model rejects.
 *
 * The location comes from the path of [e]. The message comes from the deepest Jackson cause, because a type that
 * reads its own node (a delegating creator) throws that cause with the rest of the path.
 */
private fun misfit(
    e: JacksonException,
    document: LocatedDocument,
): Diagnostic {
    // The root is always a mapping, so Jackson fails at a key or element: the path is never empty.
    val path = e.path.map { (it.propertyName ?: it.index).toString() }

    val cause =
        generateSequence<Throwable>(e) { it.cause }
            .filterIsInstance<JacksonException>()
            .last()

    val message =
        "the contract passes the JSON Schema but does not fit the contract model at /${path.joinToString("/")}: " +
            cause.message
    val pointer = JsonPointer.of(path)

    return Diagnostic(Severity.ERROR, Code.SCHEMA, message, document.locate(pointer))
}
