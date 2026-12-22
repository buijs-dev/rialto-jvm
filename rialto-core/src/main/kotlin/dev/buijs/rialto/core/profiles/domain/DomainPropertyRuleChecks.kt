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

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.model.Property
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.api.model.TypeExpression
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks the rules that relate a property to other properties of its type, and the use of `uniqueItems`.
 *
 * Every problem is reported as `RIALTO-P038`.
 *
 * **Conditions.** `requiredWhen` and `absentWhen` are only allowed on a nullable property. They name another enum
 * property and some of its members. A property with both rules must name the same properties in each, without a shared
 * member (D3.6).
 *
 * **Bounds.** `minimumOf` and `maximumOf` name another property with the same ordered scalar. Either property may hold
 * that scalar through a wrapper (D3.7).
 *
 * **Unique items.** `uniqueItems` is only allowed on a `list<T>` (D3.8).
 */
internal class DomainPropertyRuleChecks(
    private val context: CheckContext,
) {
    private val types = ContractTypes(context.contract)

    /**
     * The property under check.
     *
     * @property name the name of the property
     * @property property the declaration of the property
     * @property properties all properties of the type that declares it
     * @property at the location of the property in the contract
     */
    private class Checked(
        val name: String,
        val property: Property,
        val properties: Map<String, Property>,
        val at: Pointer,
    )

    /**
     * Checks the rules of the property [name].
     *
     * @param properties all properties of the type that declares it
     * @param at the location of the property in the contract
     */
    fun check(
        name: String,
        property: Property,
        properties: Map<String, Property>,
        at: Pointer,
    ) {
        val checked = Checked(name, property, properties, at)
        condition(REQUIRED_WHEN, property.requiredWhen, checked)
        condition(ABSENT_WHEN, property.absentWhen, checked)
        both(name, property, at)
        bound(MINIMUM_OF, property.minimumOf, checked)
        bound(MAXIMUM_OF, property.maximumOf, checked)
        if (property.uniqueItems && property.typeExpression !is TypeExpression.ListOf) {
            error(
                message = "'uniqueItems' applies to list<T> only, not to '${property.type}'",
                at = at / ContractKeys.UNIQUE_ITEMS,
                requirement = "D3.8",
            )
        }
    }

    private fun error(
        message: String,
        at: Pointer,
        requirement: String,
    ) = context.error(Code.PROPERTY_RULE, message, at.text, requirement = requirement)

    /**
     * Checks one condition rule of a property, `requiredWhen` or `absentWhen` (D3.6).
     *
     * The property must be nullable. Each property that the rule names must be another enum property of the same type,
     * and the listed values must be members of that enum.
     *
     * @param rule the key of the rule in the contract
     */
    private fun condition(
        rule: String,
        condition: Map<String, List<String>>,
        checked: Checked,
    ) {
        if (condition.isEmpty()) {
            return
        }

        val name = checked.name
        val ruleAt = checked.at / rule
        if (!checked.property.nullable) {
            error(
                message = "'$name' declares $rule but is not nullable",
                at = ruleAt,
                requirement = "D3.6",
            )
        }

        condition.forEach { (other, members) ->
            val conditionAt = ruleAt / other
            val enum = checked.properties[other]?.takeIf { other != name }?.let { enumOf(it) }
            if (enum == null) {
                error(
                    message = "$rule of '$name' names '$other', which is not another enum property of its type",
                    at = conditionAt,
                    requirement = "D3.6",
                )
                return@forEach
            }

            members.forEachIndexed { index, member ->
                if (member !in enum.members) {
                    error(
                        message = "'$member' is not a member of the enum of '$other'",
                        at = conditionAt / index,
                        requirement = "D3.6",
                    )
                }
            }
        }
    }

    /**
     * Checks a property that declares both `requiredWhen` and `absentWhen` (D3.6).
     *
     * Both rules must name the same properties. They must not share a member, because the property would then be
     * required and absent at the same time.
     */
    private fun both(
        name: String,
        property: Property,
        at: Pointer,
    ) {
        if (property.requiredWhen.isEmpty() || property.absentWhen.isEmpty()) {
            return
        }

        if (property.requiredWhen.keys != property.absentWhen.keys) {
            error(
                message =
                    "'$name' is required while ${property.requiredWhen.keys} and absent while " +
                        "${property.absentWhen.keys}: both rules name the same property",
                at = at / ABSENT_WHEN,
                requirement = "D3.6",
            )
            return
        }

        property.absentWhen.forEach { (other, members) ->
            val required = property.requiredWhen.getValue(other)
            members.forEachIndexed { index, member ->
                if (member in required) {
                    error(
                        message = "'$name' is both required and absent while '$other' is '$member'",
                        at = at / ABSENT_WHEN / other / index,
                        requirement = "D3.6",
                    )
                }
            }
        }
    }

    private fun enumOf(property: Property): TypeDecl.Enum? =
        types.declarationOf(property.typeExpression) as? TypeDecl.Enum

    /**
     * Checks that `minimumOf` or `maximumOf` names another property with the same ordered scalar (D3.7).
     *
     * @param key the key of the rule in the contract
     * @param other the property that the rule names, or null when the rule is not declared
     */
    private fun bound(
        key: String,
        other: String?,
        checked: Checked,
    ) {
        if (other == null) {
            return
        }

        val name = checked.name
        val bound = checked.properties[other]?.takeIf { other != name }
        if (bound == null) {
            error(
                message = "$key of '$name' names '$other', which is not another property of its type",
                at = checked.at / key,
                requirement = "D3.7",
            )
            return
        }

        val scalar = orderedScalar(checked.property)
        if (scalar == null || scalar != orderedScalar(bound)) {
            error(
                message =
                    "$key of '$name' needs the same ordered scalar on both sides, not '${checked.property.type}' " +
                        "and '${bound.type}'",
                at = checked.at / key,
                requirement = "D3.7",
            )
        }
    }

    /** Returns the ordered scalar that a property holds, directly or through a wrapper, or null for any other type. */
    private fun orderedScalar(property: Property): String? =
        types.scalarOf(property.typeExpression)?.name?.takeIf { it in TypeExpression.Scalar.ORDERED }

    private companion object {
        const val REQUIRED_WHEN = "requiredWhen"
        const val ABSENT_WHEN = "absentWhen"
        const val MINIMUM_OF = "minimumOf"
        const val MAXIMUM_OF = "maximumOf"
    }
}
