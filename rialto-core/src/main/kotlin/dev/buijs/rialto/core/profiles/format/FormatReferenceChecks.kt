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

package dev.buijs.rialto.core.profiles.format

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.model.api.SourceKind
import dev.buijs.rialto.core.sources.SchemaRefs
import dev.buijs.rialto.core.sources.api.OpenApiOperation
import dev.buijs.rialto.core.sources.api.SourceContent
import dev.buijs.rialto.core.sources.api.SourceRef
import dev.buijs.rialto.core.sources.api.Sources
import dev.buijs.rialto.core.utilities.JsonPointer
import dev.buijs.rialto.core.utilities.orBug
import dev.buijs.rialto.core.validation.CheckContext

/**
 * Checks that each [Reference] resolves (K1.2).
 *
 * A name must be declared (`RIALTO-K004`).
 *
 * An external reference `<source>#<location>` must meet these rules:
 * - the source is declared (`RIALTO-K004`)
 * - a reference per source is under the name of its source (`RIALTO-K004`)
 * - the key accepts that kind of source (K1.13, `RIALTO-S007`)
 * - the source has the location (`RIALTO-S002`), and an SQL source has the table in one SQL schema only
 * - a REST binding points at an operation (`RIALTO-S002`)
 * - a mapping side points at a schema (K1.13, `RIALTO-S007`)
 * - a tool can follow every `$ref` that the reference reaches (K1.12, `RIALTO-S006`)
 * - every `$ref` that the reference reaches points at something (`RIALTO-S002`)
 */
internal class FormatReferenceChecks(
    private val context: CheckContext,
) {
    private val contract = context.contract

    private val declared: Map<ReferenceKind, Set<String>> =
        ReferenceKind.entries.associateWith { kind ->
            when (kind) {
                ReferenceKind.TYPE -> {
                    contract.types.keys
                }
                ReferenceKind.DATA -> {
                    contract.types.keys + contract.shapes.keys
                }
                ReferenceKind.SHAPE -> {
                    contract.shapes.keys
                }
                ReferenceKind.OPERATION -> {
                    contract.operations.keys
                }
                ReferenceKind.EVENT -> {
                    contract.events.keys
                }
                ReferenceKind.VIEW -> {
                    contract.views.keys
                }
                ReferenceKind.PROVIDER -> {
                    contract.auth
                        ?.providers
                        ?.keys
                        .orEmpty()
                }
                ReferenceKind.SOURCE -> {
                    contract.sources.keys
                }
            }
        }

    /** Checks each of [references], in their order. */
    fun check(references: List<Reference>) = references.forEach(::check)

    fun check(reference: Reference) =
        when (reference) {
            is Reference.Name -> name(reference)
            is Reference.External -> external(reference)
        }

    private fun name(reference: Reference.Name) {
        if (reference.name !in declared.getValue(reference.kind)) {
            context.error(
                code = Code.UNRESOLVED_REFERENCE,
                message = "Unknown ${reference.kind.label} '${reference.name}'",
                pointer = reference.pointer.text,
            )
        }
    }

    /**
     * Checks an external reference `<source>#<location>`.
     *
     * When the key does not accept the kind of source, only that is reported and the location is not looked up (K1.13).
     * When a declared source could not be loaded, nothing is reported here, because loading already reported it.
     *
     * The checks on what the reference points at run only when the location resolves.
     */
    private fun external(reference: Reference.External) {
        val ref = SourceRef.of(reference.reference)
        if (reference.source != null && reference.source != ref.source) {
            context.error(
                code = Code.UNRESOLVED_REFERENCE,
                message = "'${reference.reference}' points into '${ref.source}', but its key is '${reference.source}'",
                pointer = reference.pointer.text,
                hint = "Write the reference under the name of its source",
            )
            return
        }

        val kind = contract.sources[ref.source]?.kind
        if (kind != null && kind !in reference.use.kinds) {
            context.error(
                code = Code.SOURCE_KIND,
                message =
                    "'${reference.reference}' points into the ${kind.label} source '${ref.source}', but this key " +
                        "accepts ${reference.use.label}",
                pointer = reference.pointer.text,
                requirement = "K1.13",
            )
            return
        }

        val resolution = context.sources.resolve(reference.reference, contract.sources.keys)
        when (resolution) {
            Sources.Resolution.UnknownSource -> {
                context.error(
                    code = Code.UNRESOLVED_REFERENCE,
                    message = "Unknown source '${ref.source}' in '${reference.reference}'",
                    pointer = reference.pointer.text,
                )
            }
            is Sources.Resolution.Missing -> {
                context.error(
                    code = Code.SOURCE_REFERENCE,
                    message = "'${ref.location}' does not exist in ${resolution.source.file.fileName}",
                    pointer = reference.pointer.text,
                )
            }
            is Sources.Resolution.Ambiguous -> {
                context.error(
                    code = Code.SOURCE_REFERENCE,
                    message = "'${ref.location}' is in more than one SQL schema of ${resolution.source.file.fileName}",
                    pointer = reference.pointer.text,
                    hint =
                        "A reference cannot name an SQL schema, so leave all but one of these out of the source: " +
                            resolution.tables.joinToString(),
                )
            }
            Sources.Resolution.Resolved, Sources.Resolution.Unloaded -> {
            }
        }

        if (resolution == Sources.Resolution.Resolved) {
            operation(reference, ref)
            schema(reference, ref)
            reached(reference, ref)
        }
    }

    /** Checks that a REST binding lands on an operation, not on a path item or an element inside an operation. */
    private fun operation(
        reference: Reference.External,
        ref: SourceRef,
    ) {
        if (reference.operation && OpenApiOperation.of(reference.reference) == null) {
            context.error(
                code = Code.SOURCE_REFERENCE,
                message = "'${ref.location}' is not an OpenAPI operation /paths/<path>/<method>",
                pointer = reference.pointer.text,
            )
        }
    }

    /**
     * Checks that a mapping side points at a schema (K1.13, `RIALTO-S007`).
     *
     * In an OpenAPI or AsyncAPI document, a schema is an object directly under `#/components/schemas`. An element
     * inside such a schema does not count. In a JSON Schema document, every object is a schema, including the root.
     */
    private fun schema(
        reference: Reference.External,
        ref: SourceRef,
    ) {
        if (reference.use != ReferenceSourceUse.SCHEMA) {
            return
        }

        val named = ref.location.startsWith(SCHEMAS) && '/' !in ref.location.removePrefix(SCHEMAS)
        val jsonSchema = contract.sources.getValue(ref.source).kind == SourceKind.JSONSCHEMA
        val schemaSource = jsonSchema || named
        val element = context.sources.element(reference.reference)
        val schema = schemaSource && element.orBug("The reference '${reference.reference}' points at nothing").isObject

        if (!schema) {
            context.error(
                code = Code.SOURCE_KIND,
                message = "'${reference.reference}' is not a schema: a mapping side points at a schema",
                pointer = reference.pointer.text,
                hint =
                    "Point at a schema under #$SCHEMAS in an OpenAPI or AsyncAPI document, or at an object in a " +
                        "JSON Schema document",
                requirement = "K1.13",
            )
        }
    }

    /**
     * Checks each `$ref` that a reference reaches in its document.
     *
     * A tool must be able to follow the `$ref` (K1.12, `RIALTO-S006`), and it must point at something in the document
     * (K1.2, `RIALTO-S002`). A `$dynamicRef`, a `$recursiveRef` and an `$id` below the root are also reported as
     * `RIALTO-S006`. SQL sources have no `$ref` and are skipped.
     */
    private fun reached(
        reference: Reference.External,
        ref: SourceRef,
    ) {
        val source = context.sources.loaded.getValue(ref.source) as? SourceContent.Document ?: return
        val places = listOfNotNull(ref.location, sharedParameters(reference))
        places.flatMap { SchemaRefs.reached(source.document, it) }.distinct().forEach { finding ->
            val at = "${finding.keyword} '${finding.value}' at ${source.file.fileName}#${finding.pointer}"
            when (finding) {
                is SchemaRefs.Finding.Unsupported -> {
                    context.error(
                        code = Code.SOURCE_REF_FORM,
                        message = "'${reference.reference}' reaches $at, which a tool does not follow",
                        pointer = reference.pointer.text,
                        hint =
                            $$"Only a $ref '#' or '#/…' within the same document is followed; bundle other schemas " +
                                "into it",
                    )
                }
                is SchemaRefs.Finding.Dangling -> {
                    context.error(
                        code = Code.SOURCE_REFERENCE,
                        message = "'${reference.reference}' reaches $at, which points at nothing in the document",
                        pointer = reference.pointer.text,
                    )
                }
            }
        }
    }

    /** Returns where the path item of an operation declares the parameters that it shares with the other operations. */
    private fun sharedParameters(reference: Reference.External): String? =
        if (reference.operation) {
            OpenApiOperation.of(reference.reference)?.let { JsonPointer.of("paths", it.path, "parameters") }
        } else {
            null
        }

    private companion object {
        /** The location of the schemas in an OpenAPI or AsyncAPI document. */
        const val SCHEMAS = "/components/schemas/"
    }
}
