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

package dev.buijs.rialto.core.capabilities

import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.ListSpec
import dev.buijs.rialto.core.model.Values
import dev.buijs.rialto.core.validation.Pointer

/** Finds the query capabilities of list operations; both ends of a list need them, so they have no side. */
internal fun queryRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.QUERY) {
        contract.operations.forEach { (name, operation) ->
            operation.list?.let { list(Pointer.of(Keys.OPERATIONS, name, Keys.LIST), it) }
        }
    }

private fun Found.list(
    at: Pointer,
    list: ListSpec,
) {
    list.filter?.encoding?.let { add("filter.$it", at / Keys.FILTER / Keys.ENCODING) }
    list.sort?.encoding?.let { add("sort.$it", at / Keys.SORT / Keys.ENCODING) }
    add("pagination.${list.pagination.strategy}", at / Keys.PAGINATION / Keys.STRATEGY)
    // `none` counts nothing; `inline` and `operation` are counts, a capability each (Q5.1).
    val count = list.count?.strategy
    if (count != null && count != Values.NONE) {
        add("count.$count", at / Keys.COUNT / Keys.STRATEGY)
    }
}
