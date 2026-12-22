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

package dev.buijs.rialto.core.profiles.domain

import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractChecks
import dev.buijs.rialto.core.validation.Pointer

/**
 * Runs the checks of the domain profile (D) over `types` and `shapes`.
 *
 * The checks are:
 * - the rules for entities and unions ([DomainTypeChecks])
 * - the bounds and default of each property ([DomainContradictionChecks])
 * - the rules that relate a property to other properties ([DomainPropertyRuleChecks])
 * - relations and ownership ([DomainRelationChecks])
 * - shapes ([DomainShapeChecks])
 *
 * They only run when the format checks found no error. Every name they look up is therefore declared, and every type
 * expression is valid.
 */
internal object DomainChecks : ContractChecks {
    override fun run(context: CheckContext) {
        DomainTypeChecks(context).run()
        val contradictions = DomainContradictionChecks(context)
        val rules = DomainPropertyRuleChecks(context)
        context.contract.types.forEach { (name, type) ->
            val properties = type.declared
            properties.forEach { (property, declaration) ->
                val at = Pointer.of(ContractKeys.TYPES, name, ContractKeys.PROPERTIES, property)
                contradictions.check(property, declaration, at)
                rules.check(property, declaration, properties, at)
            }
        }

        DomainRelationChecks(context).run()
        DomainShapeChecks(context).run()
    }
}
