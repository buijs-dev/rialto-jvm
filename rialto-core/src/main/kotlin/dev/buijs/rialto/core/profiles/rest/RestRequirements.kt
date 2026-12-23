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

package dev.buijs.rialto.core.profiles.rest

import dev.buijs.rialto.core.capabilities.Profiles
import dev.buijs.rialto.core.capabilities.RequirementCollector
import dev.buijs.rialto.core.capabilities.api.Requirement
import dev.buijs.rialto.core.capabilities.api.RequirementSide
import dev.buijs.rialto.core.capabilities.capabilities
import dev.buijs.rialto.core.capabilities.carriesBinary
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.Operation
import dev.buijs.rialto.core.validation.Pointer

/**
 * Finds the REST capabilities of the operations.
 *
 * These are models, client and server adapters, binaries, preconditions and conditional reads.
 */
internal fun restRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.REST) {
        contract.operations.forEach { (name, operation) ->
            operation(contract, Pointer.of(ContractKeys.OPERATIONS, name), operation)
        }
    }

private fun RequirementCollector.operation(
    contract: Contract,
    at: Pointer,
    operation: Operation,
) {
    if (operation.rest != null) {
        binding(contract, at / ContractKeys.REST, operation)
    }

    if (operation.precondition != null) {
        add("concurrency", at / ContractKeys.PRECONDITION)
    }

    if (operation.conditional != null) {
        add("conditional-read", at / ContractKeys.CONDITIONAL)
    }
}

/**
 * Adds the REST binding of an operation.
 *
 * A binding needs a model, a client adapter and a server adapter. It also needs `rest.binary` when the input or output
 * has a binary property.
 */
private fun RequirementCollector.binding(
    contract: Contract,
    at: Pointer,
    operation: Operation,
) {
    add("model", at)
    add("client", at, RequirementSide.CLIENT)
    add("server", at, RequirementSide.SERVER)
    val data = listOfNotNull(operation.input, operation.outputType)
    if (data.any { contract.carriesBinary(it) }) {
        add("binary", at)
    }
}
