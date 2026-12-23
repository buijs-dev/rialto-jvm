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
import com.fasterxml.jackson.annotation.JsonValue
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import tools.jackson.databind.JsonNode

/** What a client can ask of an operation that returns a list (query profile, Q). */
public data class OperationList(
    val fields: Map<String, OperationListField>,
    val filter: OperationListFilter? = null,
    val sort: OperationListSort? = null,
    val pagination: OperationListPagination,
    val count: OperationListCount? = null,
    /**
     * How the list maps onto the request and response. Null for a local list, which is a list without `rest` (Q1.6).
     */
    val wire: OperationListWire? = null,
)

/**
 * A field of a list that a client can filter or sort on.
 *
 * @property path the path of the property, or null when it is the name of the field
 * @property filter the operators with which the client can filter
 * @property sort whether the client can sort on the field
 */
public data class OperationListField(
    val path: String? = null,
    val filter: List<String> = emptyList(),
    val sort: Boolean = false,
)

/** How a client writes a filter, and how large that filter can be. */
public data class OperationListFilter(
    val encoding: String? = null,
    val maxLength: Int? = null,
    val maxDepth: Int? = null,
)

/**
 * The `sort` of a list (Q1.3, Q3.1).
 *
 * When the client can sort, [encoding] is how it writes the order and [default] is the order when it does not choose
 * one. Otherwise the list has a [fixed] order that the client cannot change. In both cases the [tiebreaker] comes last.
 */
public data class OperationListSort(
    val encoding: String? = null,
    val default: List<OperationListSortKey> = emptyList(),
    val tiebreaker: OperationListTiebreaker,
    val fixed: List<OperationListSortKey> = emptyList(),
)

/**
 * The field that decides the order of elements that are otherwise equal (Q1.3).
 *
 * @property direction `asc` or `desc`, or null when the contract does not declare a direction
 */
public data class OperationListTiebreaker(
    val field: String,
    val direction: String? = null,
) {
    /** The [direction], or `asc` when the contract does not declare one (Q1.3). */
    @get:JsonIgnore
    val effectiveDirection: String get() = direction ?: ContractValues.ASC

    /**
     * Returns the tiebreaker as a contract writes it.
     *
     * This is only the field name when [direction] is null, and `{field, direction}` otherwise.
     */
    @JsonValue
    public fun json(): Any =
        if (direction == null) {
            field
        } else {
            mapOf(ContractKeys.FIELD to field, ContractKeys.DIRECTION to direction)
        }

    public companion object {
        @JvmStatic
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public fun of(node: JsonNode): OperationListTiebreaker =
            if (node.isString) {
                OperationListTiebreaker(node.asString())
            } else {
                OperationListTiebreaker(
                    field = node.path(ContractKeys.FIELD).asString(),
                    direction = node.path(ContractKeys.DIRECTION).takeIf { it.isString }?.asString(),
                )
            }
    }
}

/** One field to sort on, with `asc` or `desc` as its [direction]. */
public data class OperationListSortKey(
    val field: String,
    val direction: String,
)

/** How a list is cut into pages, such as with the [strategy] `offset` or `cursor`. */
public data class OperationListPagination(
    val strategy: String,
    val limit: OperationListLimit,
)

/** The size of a page, when the client does not choose one and at most. */
public data class OperationListLimit(
    val default: Int,
    val max: Int,
)

/**
 * How a client gets the total number of elements.
 *
 * @property strategy `none`, `inline` for a count in the response, or `operation` for an operation of its own
 * @property operation the operation that counts, for the strategy `operation`
 */
public data class OperationListCount(
    val strategy: String,
    val response: String? = null,
    val operation: String? = null,
)

/**
 * The place of each part of a list in the HTTP request and response.
 *
 * @property parameters per part, such as the filter, the name of the query parameter
 * @property response per part, such as the items, its place in the response
 */
public data class OperationListWire(
    val parameters: Map<String, String>,
    val response: Map<String, String>,
)
