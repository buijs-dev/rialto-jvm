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

import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractChecks
import dev.buijs.rialto.core.validation.Pointer

/**
 * Runs the checks of the REST profile (R) on each operation.
 *
 * - [RestParameterChecks] checks that each parameter of the API belongs to a property.
 * - [RestListOutputChecks] checks that a plain list is bounded and is an array in the API.
 *
 * They only run on a contract without errors in its format. Each `rest` therefore points at an operation in a loaded
 * OpenAPI document, and every type that an operation names exists.
 */
internal object RestChecks : ContractChecks {
    /** Always true, because the parameters and the responses are in the OpenAPI documents. */
    override val needsSources: Boolean = true

    override fun run(context: CheckContext) {
        val parameters = RestParameterChecks(context)
        val listOutput = RestListOutputChecks(context)
        context.contract.operations.forEach { (name, operation) ->
            val at = Pointer.of(ContractKeys.OPERATIONS, name)
            val bindings = RestBinding.of(operation, context)
            parameters.check(name, operation, bindings, at)
            listOutput.check(operation, bindings, at)
        }
    }
}
