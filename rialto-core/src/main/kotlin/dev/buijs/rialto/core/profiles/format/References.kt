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

import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.SourceKind
import dev.buijs.rialto.core.validation.Pointer

/**
 * The kinds of contract element that a name can refer to.
 *
 * [DATA] accepts either a type or a shape.
 *
 * @property label the name of the kind in a finding
 */
internal enum class ReferenceKind(
    val label: String,
) {
    TYPE(ContractKeys.TYPE),
    DATA("${ContractKeys.TYPE} or ${ContractKeys.SHAPE}"),
    SHAPE(ContractKeys.SHAPE),
    OPERATION(ContractKeys.OPERATION),
    EVENT(ContractKeys.EVENT),
    VIEW(ContractKeys.VIEW),
    PROVIDER(ContractKeys.PROVIDER),
    SOURCE(ContractKeys.SOURCE),
}

/**
 * The kinds of source that a key accepts for its external reference `<source>#<location>` (K1.13).
 *
 * A mapping side ([SCHEMA]) must also point at a schema, not just at any location in the source.
 *
 * @property kinds the source kinds the reference may point into
 * @property label the description of those kinds in a finding
 */
internal enum class ReferenceSourceUse(
    val kinds: Set<SourceKind>,
    val label: String,
) {
    OPENAPI(kinds = setOf(SourceKind.OPENAPI), label = "an openapi source"),
    ASYNCAPI(kinds = setOf(SourceKind.ASYNCAPI), label = "an asyncapi source"),
    SQL(kinds = setOf(SourceKind.SQL), label = "an sql source"),
    SCHEMA(
        kinds = setOf(SourceKind.OPENAPI, SourceKind.ASYNCAPI, SourceKind.JSONSCHEMA),
        label = "a schema in an openapi, asyncapi or jsonschema source",
    ),
}

/**
 * A place in the contract that refers to something else.
 *
 * A [Name] refers to a contract element by its name. An [External] refers to a location in a source, written as
 * `<source>#<location>`.
 *
 * Collecting references only reads the contract. [FormatReferenceChecks] decides whether each reference resolves.
 */
internal sealed interface Reference {
    val pointer: Pointer

    data class Name(
        val kind: ReferenceKind,
        val name: String,
        override val pointer: Pointer,
    ) : Reference

    data class External(
        val reference: String,
        override val pointer: Pointer,
        /** The kinds of source that the key of this reference accepts (K1.13). */
        val use: ReferenceSourceUse,
        /** Whether the reference must point at an OpenAPI operation, as a REST binding does. */
        val operation: Boolean = false,
        /** The source that the key of this reference names, or null when the key is not the name of a source. */
        val source: String? = null,
    ) : Reference
}

/**
 * Collects the references of a section in the order they are added.
 *
 * A name or reference that is not set in the contract is null and is skipped.
 */
internal class ReferenceCollector {
    val references: List<Reference>
        field = mutableListOf<Reference>()

    fun name(
        kind: ReferenceKind,
        name: String?,
        at: Pointer,
    ) {
        if (name != null) {
            references += Reference.Name(kind, name, at)
        }
    }

    fun type(
        name: String?,
        at: Pointer,
    ) = name(ReferenceKind.TYPE, name, at)

    /** Adds a reference to a type or a shape, unless [name] is null. */
    fun data(
        name: String?,
        at: Pointer,
    ) = name(ReferenceKind.DATA, name, at)

    fun operation(
        name: String?,
        at: Pointer,
    ) = name(ReferenceKind.OPERATION, name, at)

    fun event(
        name: String?,
        at: Pointer,
    ) = name(ReferenceKind.EVENT, name, at)

    fun view(
        name: String?,
        at: Pointer,
    ) = name(ReferenceKind.VIEW, name, at)

    /** Adds a reference for each of [names], located at its index under [at]. */
    fun each(
        kind: ReferenceKind,
        names: List<String>,
        at: Pointer,
    ) = names.forEachIndexed { index, name -> name(kind, name, at / index) }

    /**
     * Adds one side of a mapping.
     *
     * A [reference] with a `#` points at a schema in a source. Any other [reference] is the name of a type or shape.
     */
    fun dataOrSchema(
        reference: String,
        at: Pointer,
    ) = if ('#' in reference) external(reference, at, ReferenceSourceUse.SCHEMA) else data(reference, at)

    /**
     * Adds an external reference `<source>#<location>` into a kind of source that [use] accepts, unless [reference] is
     * null.
     */
    fun external(
        reference: String?,
        at: Pointer,
        use: ReferenceSourceUse,
    ) {
        if (reference != null) {
            references += Reference.External(reference, at, use)
        }
    }

    /**
     * Adds a reference that must point at an OpenAPI operation, written as `<source>#/paths/<path>/<method>`.
     *
     * @param source the source that the key of the reference names, or null when its key is `rest` itself
     */
    fun restOperation(
        reference: String,
        at: Pointer,
        source: String? = null,
    ) {
        references +=
            Reference.External(
                reference = reference,
                pointer = at,
                use = ReferenceSourceUse.OPENAPI,
                operation = true,
                source = source,
            )
    }

    /** Adds a reference to a table of an SQL source, written as `<source>#<table>`. */
    fun table(
        table: String,
        at: Pointer,
    ) = external(table, at, ReferenceSourceUse.SQL)

    /**
     * Adds a reference to [column] of [table], unless [column] is null.
     *
     * The [table] is written as `<source>#<table>`.
     */
    fun column(
        table: String,
        column: String?,
        at: Pointer,
    ) = external(column?.let { "$table.$it" }, at, ReferenceSourceUse.SQL)
}

/** Returns the references that [block] adds, in the order it adds them. */
internal fun collectReferences(block: ReferenceCollector.() -> Unit): List<Reference> =
    ReferenceCollector().apply(block).references
