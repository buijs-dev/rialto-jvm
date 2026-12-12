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

package dev.buijs.rialto.core.validation.format

import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.SourceKind
import dev.buijs.rialto.core.validation.Pointer

/**
 * The kinds of contract element a name can refer to.
 *
 * [label] names the kind in a finding; [DATA] accepts either a type or a shape.
 */
internal enum class Kind(
    val label: String,
) {
    TYPE(Keys.TYPE),
    DATA("${Keys.TYPE} or ${Keys.SHAPE}"),
    SHAPE(Keys.SHAPE),
    OPERATION(Keys.OPERATION),
    EVENT(Keys.EVENT),
    VIEW(Keys.VIEW),
    PROVIDER(Keys.PROVIDER),
    SOURCE(Keys.SOURCE),
}

/**
 * The kinds of source a key accepts for its `<source>#<location>` (K1.13).
 *
 * [kinds] are the source kinds it may point into, and [label] names them in a finding. A mapping side ([SCHEMA]) must
 * also point at a schema itself, not just anywhere in such a source.
 */
internal enum class SourceUse(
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
 * One place in the contract that refers to something else.
 *
 * A [Name] refers to a contract element by name; an [External] is a `<source>#<location>` in a source. Collecting
 * the references of a section only reads the model; [ReferenceChecks] decides whether each one resolves.
 */
internal sealed interface Reference {
    val pointer: Pointer

    data class Name(
        val kind: Kind,
        val name: String,
        override val pointer: Pointer,
    ) : Reference

    data class External(
        val reference: String,
        override val pointer: Pointer,
        /** The kinds of source its key accepts (K1.13). */
        val use: SourceUse,
        /** Whether it must name an OpenAPI operation, `/paths/<path>/<method>`, as a REST binding does. */
        val operation: Boolean = false,
    ) : Reference
}

/**
 * Collects the references of a section in the order they are added.
 *
 * A name or reference that is null (not set in the contract) is skipped.
 */
internal class ReferenceCollector {
    val references: List<Reference>
        field = mutableListOf<Reference>()

    fun name(
        kind: Kind,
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
    ) = name(Kind.TYPE, name, at)

    /** Adds a reference to a type or a shape, when [name] is set. */
    fun data(
        name: String?,
        at: Pointer,
    ) = name(Kind.DATA, name, at)

    fun operation(
        name: String?,
        at: Pointer,
    ) = name(Kind.OPERATION, name, at)

    fun event(
        name: String?,
        at: Pointer,
    ) = name(Kind.EVENT, name, at)

    fun view(
        name: String?,
        at: Pointer,
    ) = name(Kind.VIEW, name, at)

    /** Adds a reference for each of [names], each located at its index under [at]. */
    fun each(
        kind: Kind,
        names: List<String>,
        at: Pointer,
    ) = names.forEachIndexed { index, name -> name(kind, name, at / index) }

    /** Adds a side of a mapping: a schema in a source when [reference] contains `#`, else a type or shape name. */
    fun dataOrSchema(
        reference: String,
        at: Pointer,
    ) = if ('#' in reference) external(reference, at, SourceUse.SCHEMA) else data(reference, at)

    /** Adds a `<source>#<location>` that must point into a source of a kind [use] accepts, when it is set. */
    fun external(
        reference: String?,
        at: Pointer,
        use: SourceUse,
    ) {
        if (reference != null) {
            references += Reference.External(reference, at, use)
        }
    }

    /** Adds a reference that must name an OpenAPI operation, `<source>#/paths/<path>/<method>`. */
    fun restOperation(
        reference: String,
        at: Pointer,
    ) {
        references += Reference.External(reference, at, SourceUse.OPENAPI, operation = true)
    }

    /** Adds a reference to a table of an SQL source, `<source>#<table>`. */
    fun table(
        table: String,
        at: Pointer,
    ) = external(table, at, SourceUse.SQL)

    /** Adds a reference to [column] of [table], `<source>#<table>.<column>`, when [column] is set. */
    fun column(
        table: String,
        column: String?,
        at: Pointer,
    ) = external(column?.let { "$table.$it" }, at, SourceUse.SQL)
}

/** Returns the references [block] adds, in the order it adds them. */
internal fun collectReferences(block: ReferenceCollector.() -> Unit): List<Reference> =
    ReferenceCollector().apply(block).references
