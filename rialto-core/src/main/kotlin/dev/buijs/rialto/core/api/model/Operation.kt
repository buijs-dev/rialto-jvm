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

package dev.buijs.rialto.core.api.model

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

/** The `rest` of an operation: one OpenAPI operation, or one per API source. */
public sealed class OperationRest {
    public data class Single(
        @get:JsonValue
        val ref: String,
    ) : OperationRest()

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

public data class OperationPrecondition(
    val token: String,
    val version: String,
)

/** A conditional read, answered with 304 while the client has the current representation (R6). */
public data class OperationConditional(
    val token: String,
    val version: String,
)

public data class OperationDeprecation(
    val since: String,
    val sunset: String? = null,
    val successor: String? = null,
)

/**
 * An operation under `operations`: one thing a client can ask of the service, such as creating or listing orders.
 *
 * It ties the HTTP operation in the OpenAPI source ([rest]) to the domain: what goes in ([input]) and comes out
 * ([output]), which entity it addresses ([subject]), and what it does to it ([lifecycle], [transitionRef], [link]).
 * Most properties belong to one profile and are checked by it.
 */
public data class Operation(
    val rest: OperationRest? = null,
    val input: String? = null,
    /**
     * The type or shape of the response as written, or `list<T>` for a bare, unpaged array (R2.7).
     *
     * [outputType] is the type or shape it names in both forms.
     */
    val output: String? = null,
    /** For `output: list<T>`: the most elements the response holds (R2.7). */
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
    /** The entity the operation addresses (R1.7); with `by: actor`, the entity of the verified principal (R1.8). */
    val subject: OperationSubject? = null,
    /** Which soft-deleted rows a read returns: `include` (live and deleted) or `only` (P6.3); null for live only. */
    val deleted: OperationDeletedRows? = null,
    val idempotency: OperationIdempotency? = null,
    val batch: OperationBatch? = null,

    /**
     * The transition this operation performs (L5): `<Type>.<rule>`, or a choice of rule by a value in the request
     * body (L5.6).
     *
     * [transition] is the single rule of the first form.
     */
    @param:JsonProperty(ContractKeys.TRANSITION)
    @get:JsonProperty(ContractKeys.TRANSITION)
    val transitionRef: TransitionRef? = null,

    /** For a 'delete': the states in which the entity may be deleted (L5.9). */
    val from: List<String> = emptyList(),
    /** The one link this operation adds or removes (L6). */
    val link: OperationLink? = null,
    val emits: List<String> = emptyList(),
    val deprecated: OperationDeprecation? = null,
    val principals: List<String> = emptyList(),
    val policy: String? = null,
    val description: String? = null,
) {
    /** The single rule this operation performs, as `<Type>.<rule>`; null for a select (L5.6). */
    @get:JsonIgnore
    val transition: String? get() = transitionRef?.rule

    /**
     * The type or shape [output] names: `T` of `list<T>`, else [output] itself.
     *
     * Only a list of a named, non-nullable `T` counts as `list<T>`; any other [output] is returned unchanged.
     */
    @get:JsonIgnore
    val outputType: String? get() = output?.let { listElementOf(it) ?: it }

    /** Whether [output] is `list<T>` with a named, non-nullable `T`: a bare, unpaged array of [outputType] (R2.7). */
    @get:JsonIgnore
    val outputList: Boolean get() = output?.let(::listElementOf) != null

    /** [output] when it is one value, not `list<T>`; null otherwise. */
    @get:JsonIgnore
    val singleOutput: String? get() = output?.takeUnless { outputList }

    private companion object {
        /** The `T` of `list<T>` with a named, non-nullable `T`, or null for anything else. */
        fun listElementOf(text: String): String? {
            val list = TypeExpression.parse(text) as? TypeExpression.ListOf ?: return null
            return (list.element as? TypeExpression.Named)?.name?.takeUnless {
                list.nullableElements
            }
        }
    }
}

/**
 * The `subject` of an operation: the entity it addresses (R1.7).
 *
 * Written as the entity [type] alone, or as `{type, by}`; with [by] `actor` the identity of the entity comes from the
 * verified principal (R1.8).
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

/** Which soft-deleted rows a read returns (P6.3). */
public enum class OperationDeletedRows {
    @JsonProperty(ContractValues.INCLUDE)
    INCLUDE,

    @JsonProperty(ContractValues.ONLY)
    ONLY,
}

/** Adds or removes one link of the to-many reference [to], written `<Type>.<property>` (L6). */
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

public enum class OperationLinkAction {
    @JsonProperty(ContractValues.ADD)
    ADD,

    @JsonProperty(ContractValues.REMOVE)
    REMOVE,
}

public data class OperationIdempotency(
    val header: String,
)

/**
 * The `batch` of an operation, which handles many items in one request (L4).
 *
 * [wire] holds a JSON Pointer per role: `items` in the request, `results` in the response, and `value`, `problem`,
 * `index` and `status` within one result. The pointer `""` stands for the body itself.
 */
public data class OperationBatch(
    val atomic: Boolean,
    val maxItems: Int? = null,

    /** The JSON Pointer per role; written with its `""` pointers, which an empty-value filter would drop. */
    @get:JsonInclude(value = JsonInclude.Include.NON_EMPTY, content = JsonInclude.Include.ALWAYS)
    val wire: Map<String, String>,
) {
    public companion object {
        /** The roles of [wire] that point into an element of `results` (L4.5). */
        public val RESULT_ROLES: List<String> = listOf("value", "problem", "index", "status")
    }
}
