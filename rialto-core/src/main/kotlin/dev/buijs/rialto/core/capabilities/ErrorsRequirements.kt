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
import dev.buijs.rialto.core.validation.Pointer

/**
 * Finds the errors capabilities: how servers, clients and views handle problems.
 *
 * Nothing is found without an `errors` section. A batch operation adds `errors.batch`, and views add `errors.view`.
 */
internal fun errorsRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.ERRORS) { problems(contract) }

private fun Found.problems(contract: Contract) {
    if (contract.errors == null) {
        return
    }

    add("server", Pointer.of(Keys.ERRORS), Side.SERVER)
    add("client", Pointer.of(Keys.ERRORS), Side.CLIENT)
    contract.operations.entries.firstOrNull { it.value.batch != null }?.let { (name, _) ->
        add("batch", Pointer.of(Keys.OPERATIONS, name, Keys.BATCH), Side.SERVER)
    }

    if (contract.views.isNotEmpty()) {
        add("view", Pointer.of(Keys.VIEWS), Side.VIEW)
    }
}
