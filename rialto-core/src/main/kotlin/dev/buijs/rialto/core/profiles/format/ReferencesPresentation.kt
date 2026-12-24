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

package dev.buijs.rialto.core.profiles.format

import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.ViewAction
import dev.buijs.rialto.core.model.api.ViewAfter
import dev.buijs.rialto.core.validation.Pointer

/**
 * Returns the references of the `views` section.
 *
 * - Operations load and submit a view, edit a field, supply its options, run an action and fill the list.
 * - Other views are linked from a field, opened from the list, shown as tabs or opened after an action.
 * - Events refresh the view.
 *
 * The context of a slot is a type expression, which [FormatTypeExpressionChecks] checks.
 */
internal fun Contract.viewReferences(): List<Reference> =
    collectReferences {
        views.forEach { (name, view) ->
            val at = Pointer.of(ContractKeys.VIEWS, name)
            operation(view.load, at / ContractKeys.LOAD)
            operation(view.submit, at / ContractKeys.SUBMIT)

            view.fields.forEach { (field, declaration) ->
                val fieldAt = at / ContractKeys.FIELDS / field
                operation(declaration.edit, fieldAt / ContractKeys.EDIT)
                view(declaration.link, fieldAt / ContractKeys.LINK)
                operation(declaration.options?.operation, fieldAt / ContractKeys.OPTIONS / ContractKeys.OPERATION)
            }

            view.actions.forEach { (action, declaration) ->
                action(declaration, at / ContractKeys.ACTIONS / action)
            }

            each(ReferenceKind.VIEW, view.tabs, at / ContractKeys.TABS)

            val list = view.list
            operation(list?.operation, at / ContractKeys.LIST / ContractKeys.OPERATION)
            view(list?.open, at / ContractKeys.LIST / ContractKeys.OPEN)
            list?.actions?.forEach { (action, declaration) ->
                action(declaration, at / ContractKeys.LIST / ContractKeys.ACTIONS / action)
            }

            each(ReferenceKind.EVENT, view.refreshOn, at / ContractKeys.REFRESH_ON)
        }
    }

/** Adds the operation that [action] runs, and the view that it opens afterwards. */
private fun ReferenceCollector.action(
    action: ViewAction,
    at: Pointer,
) {
    operation(action.operation, at / ContractKeys.OPERATION)
    val after = action.after
    if (after is ViewAfter.Navigate) {
        view(after.navigate, at / ContractKeys.AFTER / ContractKeys.NAVIGATE)
    }
}

/**
 * Returns the references of the `navigation` section.
 *
 * These are the home view, and the view and badge operation of each menu entry.
 */
internal fun Contract.navigationReferences(): List<Reference> =
    collectReferences {
        val navigation = navigation ?: return@collectReferences
        view(navigation.home, Pointer.of(ContractKeys.NAVIGATION, ContractKeys.HOME))
        navigation.menus.forEach { (menu, entries) ->
            entries.forEachIndexed { index, entry ->
                val at = Pointer.of(ContractKeys.NAVIGATION, menu, index)
                view(entry.view, at / ContractKeys.VIEW)
                operation(entry.badge, at / ContractKeys.BADGE)
            }
        }
    }
