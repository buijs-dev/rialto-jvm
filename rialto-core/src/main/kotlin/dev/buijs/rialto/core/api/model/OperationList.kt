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
import com.fasterxml.jackson.annotation.JsonValue
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import tools.jackson.databind.JsonNode

public data class OperationList(
    val fields: Map<String, OperationListField>,
    val filter: OperationListFilter? = null,
    val sort: OperationListSort? = null,
    val pagination: OperationListPagination,
    val count: OperationListCount? = null,
    /** How the list maps onto the request and response; absent for a local list, one without `rest` (Q1.6). */
    val wire: OperationListWire? = null,
)

public data class OperationListField(
    val path: String? = null,
    val filter: List<String> = emptyList(),
    val sort: Boolean = false,
)

public data class OperationListFilter(
    val encoding: String? = null,
    val maxLength: Int? = null,
    val maxDepth: Int? = null,
)

/**
 * The `sort` of a list (Q1.3, Q3.1).
 *
 * Either the client sorts, in [encoding], with a [default] order, or the list has a [fixed] order the client cannot
 * change. The [tiebreaker] comes last in either.
 */
public data class OperationListSort(
    val encoding: String? = null,
    val default: List<OperationListSortKey> = emptyList(),
    val tiebreaker: OperationListTiebreaker,
    val fixed: List<OperationListSortKey> = emptyList(),
)

/** The tiebreaker of a sort: a field, ascending when it declares no [direction] (Q1.3). */
public data class OperationListTiebreaker(
    val field: String,
    val direction: String? = null,
) {
    /** [direction], or `asc` when it is absent (Q1.3). */
    @get:JsonIgnore
    val effectiveDirection: String get() = direction ?: ContractValues.ASC

    /** The tiebreaker as written: the field name alone, or `{field, direction}`. */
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

public data class OperationListSortKey(
    val field: String,
    val direction: String,
)

public data class OperationListPagination(
    val strategy: String,
    val limit: OperationListLimit,
)

public data class OperationListLimit(
    val default: Int,
    val max: Int,
)

public data class OperationListCount(
    val strategy: String,
    val response: String? = null,
    val operation: String? = null,
)

public data class OperationListWire(
    val parameters: Map<String, String>,
    val response: Map<String, String>,
)
