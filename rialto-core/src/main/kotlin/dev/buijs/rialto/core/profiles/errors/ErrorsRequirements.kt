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

package dev.buijs.rialto.core.profiles.errors

import dev.buijs.rialto.core.capabilities.Profiles
import dev.buijs.rialto.core.capabilities.RequirementCollector
import dev.buijs.rialto.core.capabilities.api.Requirement
import dev.buijs.rialto.core.capabilities.api.RequirementSide
import dev.buijs.rialto.core.capabilities.capabilities
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.validation.Pointer

/**
 * Finds the errors capabilities, which say how servers, clients and views handle problems.
 *
 * A contract without an `errors` section has none. A batch operation adds `errors.batch`, and views add `errors.view`.
 */
internal fun errorsRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.ERRORS) { problems(contract) }

private fun RequirementCollector.problems(contract: Contract) {
    if (contract.errors == null) {
        return
    }

    add("server", Pointer.of(ContractKeys.ERRORS), RequirementSide.SERVER)
    add("client", Pointer.of(ContractKeys.ERRORS), RequirementSide.CLIENT)
    contract.operations.entries.firstOrNull { it.value.batch != null }?.let { (name, _) ->
        add("batch", Pointer.of(ContractKeys.OPERATIONS, name, ContractKeys.BATCH), RequirementSide.SERVER)
    }

    if (contract.views.isNotEmpty()) {
        add("view", Pointer.of(ContractKeys.VIEWS), RequirementSide.VIEW)
    }
}
