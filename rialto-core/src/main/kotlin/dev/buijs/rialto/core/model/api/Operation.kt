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

package dev.buijs.rialto.core.model.api

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonValue
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.convertValue
import java.util.Collections

/** The `rest` of an operation, which refers to one OpenAPI operation or to one for each API source. */
public sealed class OperationRest {
    /** One OpenAPI operation, written as text. */
    public data class Single(
        @get:JsonValue
        val ref: String,
    ) : OperationRest()

    /** An OpenAPI operation for each API source, by the name of that source. */
    public data class PerSource(
        @get:JsonValue
        val refs: Map<String, String>,
    ) : OperationRest()

    /** Every reference, whatever the form. */
    @get:JsonIgnore
    public val all: List<String> get() =
        when (this) {
            is Single -> listOf(ref)
            is PerSource -> refs.values.toList()
        }

    public companion object {
        @JvmStatic
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public fun of(node: JsonNode): OperationRest =
            if (node.isString) {
                Single(node.asString())
            } else {
                PerSource(ContractMapper.json.convertValue(node))
            }
    }
}

/** The version that a client must send with a change, so that it does not overwrite a newer one. */
public data class OperationPrecondition(
    val token: String,
    val version: String,
)

/** A conditional read, which answers 304 when the client already has the current representation (R6). */
public data class OperationConditional(
    val token: String,
    val version: String,
)

/** When an operation became deprecated ([since]) and disappears ([sunset]). */
public data class OperationDeprecation(
    val since: String,
    val sunset: String? = null,
    val successor: String? = null,
)

/**
 * One thing a client can ask of the service, such as creating or listing orders.
 *
 * An operation is declared under `operations`. It connects the HTTP operation in the OpenAPI source ([rest]) to the
 * domain:
 *
 * - [input] is what goes in, and [output] is what comes out.
 * - [subject] is the entity that the operation addresses.
 * - [lifecycle], [transitionRef] and [link] describe what the operation does to that entity.
 *
 * Most properties belong to one profile, which also checks them.
 */
public data class Operation(
    val rest: OperationRest? = null,
    val input: String? = null,
    /**
     * The type or shape of the response as written, or `list<T>` for a plain list, an array without pages (R2.7).
     *
     * In both forms, [outputType] is the type or shape that is named.
     */
    val output: String? = null,
    /** For `output: list<T>`, the largest number of elements in the response (R2.7). */
    val maxItems: Int? = null,
    val precondition: OperationPrecondition? = null,
    val conditional: OperationConditional? = null,
    val handler: String? = null,
    val list: OperationList? = null,
    /** Per OpenAPI path or query parameter, the property path it addresses (R1.5). */
    val parameters: Map<String, String> = emptyMap(),
    val errors: List<String> = emptyList(),
    /** `create`, `update`, `delete` or `restore` (L3). */
    val lifecycle: String? = null,
    /**
     * The entity that the operation addresses (R1.7). With `by: actor`, this is the entity of the verified principal
     * (R1.8).
     */
    val subject: OperationSubject? = null,
    /** Which soft-deleted rows a read returns (P6.3). Null means that a read only returns live rows. */
    val deleted: OperationDeletedRows? = null,
    val idempotency: OperationIdempotency? = null,
    val batch: OperationBatch? = null,

    /**
     * The transition that this operation performs (L5).
     *
     * This is one rule, written `<Type>.<rule>`, or a choice of rule by a value in the request body (L5.6). In the
     * first form, [transition] is that rule.
     */
    @param:JsonProperty(ContractKeys.TRANSITION)
    @get:JsonProperty(ContractKeys.TRANSITION)
    val transitionRef: TransitionRef? = null,

    /** For a delete, the states in which the entity can be deleted (L5.9). */
    val from: List<String> = emptyList(),
    /** The one link this operation adds or removes (L6). */
    val link: OperationLink? = null,
    val emits: List<String> = emptyList(),
    val deprecated: OperationDeprecation? = null,
    val principals: List<String> = emptyList(),
    val policy: String? = null,
    val description: String? = null,
) {
    /**
     * The single rule that this operation performs, written `<Type>.<rule>`.
     *
     * Null when the operation has no transition, or when a value in the request body selects the rule (L5.6).
     */
    @get:JsonIgnore
    val transition: String? get() = transitionRef?.rule

    /**
     * The type or shape that [output] names.
     *
     * For `list<T>` this is `T`, provided that `T` is a named type and not nullable. Any other [output] is returned
     * unchanged.
     */
    @get:JsonIgnore
    val outputType: String? get() = output?.let { listElementOf(it) ?: it }

    /**
     * Whether [output] is `list<T>` with a named, non-nullable `T` (R2.7).
     *
     * The response is then a plain list of [outputType], without pages.
     */
    @get:JsonIgnore
    val outputList: Boolean get() = output?.let(::listElementOf) != null

    /** The [output] when it is one value. Null when there is no output, or when [outputList] is true. */
    @get:JsonIgnore
    val singleOutput: String? get() = output?.takeUnless { outputList }

    private companion object {
        /** Returns the `T` of `list<T>` when `T` is a named, non-nullable type, or null for any other [text]. */
        fun listElementOf(text: String): String? {
            val list = TypeExpression.parse(text) as? TypeExpression.ListOf ?: return null
            return (list.element as? TypeExpression.Named)?.name?.takeUnless {
                list.nullableElements
            }
        }
    }
}

/**
 * The entity that an operation addresses, declared as its `subject` (R1.7).
 *
 * The contract writes only the entity [type], or `{type, by}`. With `by: actor`, the identity of the entity comes from
 * the verified principal (R1.8).
 */
public data class OperationSubject(
    val type: String,
    val by: String? = null,
) {
    /** Whether the identity comes from the verified principal (`by: actor`, R1.8). */
    @get:JsonIgnore
    val actor: Boolean
        get() = by == ContractValues.ACTOR

    @JsonValue
    public fun json(): Any =
        if (by == null) {
            type
        } else {
            mapOf(ContractKeys.TYPE to type, ContractKeys.BY to by)
        }

    public companion object {
        @JvmStatic
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public fun of(node: JsonNode): OperationSubject =
            if (node.isString) {
                OperationSubject(node.asString())
            } else {
                OperationSubject(
                    type = node.path(ContractKeys.TYPE).asString(),
                    by = node.path(ContractKeys.BY).takeIf { it.isString }?.asString(),
                )
            }
    }
}

/**
 * Which soft-deleted rows a read returns (P6.3).
 *
 * With [INCLUDE] a read returns live and deleted rows, and with [ONLY] just the deleted rows.
 */
public enum class OperationDeletedRows {
    @JsonProperty(ContractValues.INCLUDE)
    INCLUDE,

    @JsonProperty(ContractValues.ONLY)
    ONLY,
}

/**
 * The one link of a to-many reference that an operation adds or removes (L6).
 *
 * @property to the to-many reference, written `<Type>.<property>`
 */
public data class OperationLink(
    val to: String,
    val action: OperationLinkAction,
) {
    /** The owner entity of the reference. */
    @get:JsonIgnore
    val owner: String
        get() = to.substringBefore('.')

    /** The to-many reference property of the owner. */
    @get:JsonIgnore
    val property: String
        get() = to.substringAfter('.')
}

/** Whether an operation adds the link or removes it. */
public enum class OperationLinkAction {
    @JsonProperty(ContractValues.ADD)
    ADD,

    @JsonProperty(ContractValues.REMOVE)
    REMOVE,
}

/** The [header] with the key that makes a repeated request count once (L3). */
public data class OperationIdempotency(
    val header: String,
)

/** The `batch` of an operation that handles many items in one request (L4). */
public data class OperationBatch(
    val atomic: Boolean,
    val maxItems: Int? = null,

    /**
     * The JSON Pointer for each role, where the pointer `""` stands for the body itself:
     *
     * - `items` points into the request.
     * - `results` points into the response.
     * - `value`, `problem`, `index` and `status` point into one result.
     *
     * Entries with the pointer `""` are written too, although the YAML mapper normally leaves out empty values.
     */
    @get:JsonInclude(value = JsonInclude.Include.NON_EMPTY, content = JsonInclude.Include.ALWAYS)
    val wire: Map<String, String>,
) {
    public companion object {
        /** The roles of [wire] that point into an element of `results` (L4.5). */
        public val RESULT_ROLES: List<String> =
            Collections.unmodifiableList(listOf("value", "problem", "index", "status"))
    }
}
