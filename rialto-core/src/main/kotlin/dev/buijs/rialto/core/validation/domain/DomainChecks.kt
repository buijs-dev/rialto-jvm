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

package dev.buijs.rialto.core.validation.domain

import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractChecks
import dev.buijs.rialto.core.validation.format.Pointer

/**
 * The checks of the domain profile (D) over `types` and `shapes`: the kinds of type ([TypeChecks]), each property
 * on its own ([ContradictionChecks]) and its rules on other properties ([PropertyRuleChecks]), relations and
 * ownership ([RelationChecks]), and shapes ([ShapeChecks]).
 *
 * They run on a contract whose format checks found no error, so every name they look up is declared and every type
 * expression is valid.
 */
internal object DomainChecks : ContractChecks {
    override fun run(context: CheckContext) {
        TypeChecks(context).run()
        val contradictions = ContradictionChecks(context)
        val rules = PropertyRuleChecks(context)
        context.contract.types.forEach { (name, type) ->
            val properties =
                when (type) {
                    is TypeDecl.Entity -> type.properties
                    is TypeDecl.Value -> type.properties
                    else -> emptyMap()
                }

            properties.forEach { (property, declaration) ->
                val at = Pointer.of(Keys.TYPES, name, Keys.PROPERTIES, property)
                contradictions.check(property, declaration, at)
                rules.check(property, declaration, properties, at)
            }
        }

        RelationChecks(context).run()
        ShapeChecks(context).run()
    }
}
