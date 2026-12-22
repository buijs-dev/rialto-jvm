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

package dev.buijs.rialto.core.profiles.query

import dev.buijs.rialto.core.api.capabilities.Requirement
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.OperationList
import dev.buijs.rialto.core.capabilities.Profiles
import dev.buijs.rialto.core.capabilities.RequirementCollector
import dev.buijs.rialto.core.capabilities.capabilities
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.validation.Pointer

/**
 * Finds the query capabilities of list operations.
 *
 * The capabilities have no side, because both the client and the server of a list need them.
 */
internal fun queryRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.QUERY) {
        contract.operations.forEach { (name, operation) ->
            operation.list?.let { list(Pointer.of(ContractKeys.OPERATIONS, name, ContractKeys.LIST), it) }
        }
    }

private fun RequirementCollector.list(
    at: Pointer,
    list: OperationList,
) {
    list.filter?.encoding?.let { add("filter.$it", at / ContractKeys.FILTER / ContractKeys.ENCODING) }
    list.sort?.encoding?.let { add("sort.$it", at / ContractKeys.SORT / ContractKeys.ENCODING) }
    add("pagination.${list.pagination.strategy}", at / ContractKeys.PAGINATION / ContractKeys.STRATEGY)
    // `none` counts nothing; `inline` and `operation` are counts, a capability each (Q5.1).
    val count = list.count?.strategy
    if (count != null && count != ContractValues.NONE) {
        add("count.$count", at / ContractKeys.COUNT / ContractKeys.STRATEGY)
    }
}
