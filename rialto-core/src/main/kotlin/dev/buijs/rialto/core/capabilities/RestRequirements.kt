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
import dev.buijs.rialto.core.model.Operation
import dev.buijs.rialto.core.validation.Pointer

/** Finds the REST capabilities: models, client and server adapters, binaries, preconditions and conditional reads. */
internal fun restRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.REST) {
        contract.operations.forEach { (name, operation) ->
            operation(contract, Pointer.of(Keys.OPERATIONS, name), operation)
        }
    }

private fun Found.operation(
    contract: Contract,
    at: Pointer,
    operation: Operation,
) {
    if (operation.rest != null) {
        binding(contract, at / Keys.REST, operation)
    }

    if (operation.precondition != null) {
        add("concurrency", at / Keys.PRECONDITION)
    }

    if (operation.conditional != null) {
        add("conditional-read", at / Keys.CONDITIONAL)
    }
}

/** Adds the REST binding of an operation: a model, an adapter on each side, and any binary it carries. */
private fun Found.binding(
    contract: Contract,
    at: Pointer,
    operation: Operation,
) {
    add("model", at)
    add("client", at, Side.CLIENT)
    add("server", at, Side.SERVER)
    val data = listOfNotNull(operation.input, operation.outputType)
    if (data.any { contract.carriesBinary(it) }) {
        add("binary", at)
    }
}
