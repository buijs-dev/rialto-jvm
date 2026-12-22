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

package dev.buijs.rialto.core.profiles.presentation

import dev.buijs.rialto.core.api.capabilities.Requirement
import dev.buijs.rialto.core.api.capabilities.RequirementSide
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.View
import dev.buijs.rialto.core.api.model.ViewAction
import dev.buijs.rialto.core.api.model.ViewField
import dev.buijs.rialto.core.api.model.ViewList
import dev.buijs.rialto.core.capabilities.Profiles
import dev.buijs.rialto.core.capabilities.RequirementCollector
import dev.buijs.rialto.core.capabilities.capabilities
import dev.buijs.rialto.core.capabilities.carriesBinary
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Finds the presentation capabilities of the navigation and the views.
 *
 * `presentation.action.body` is not found here, because it depends on the request body in the OpenAPI document.
 */
internal fun presentationRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.PRESENTATION, RequirementSide.VIEW) {
        contract.navigation?.let { add("navigation.menu", Pointer.of(ContractKeys.NAVIGATION)) }
        contract.views.forEach { (name, view) -> view(contract, Pointer.of(ContractKeys.VIEWS, name), view) }
    }

private fun RequirementCollector.view(
    contract: Contract,
    at: Pointer,
    view: View,
) {
    view.route?.let { add("navigation", at / ContractKeys.ROUTE) }
    view.list?.let { list(contract, at / ContractKeys.LIST, it) }
    if (view.load != null && view.list == null) {
        add("read-view", at / ContractKeys.LOAD)
    }

    view.submit?.let { form(contract, at / ContractKeys.SUBMIT, it) }
    if (view.tabs.isNotEmpty()) {
        add("tabs", at / ContractKeys.TABS)
    }

    view.fields.forEach { (field, declaration) -> field(contract, at / ContractKeys.FIELDS / field, declaration) }
    view.actions.forEach { (key, declaration) -> action(at / ContractKeys.ACTIONS / key, declaration) }
    screen(at, view)
}

private fun RequirementCollector.list(
    contract: Contract,
    at: Pointer,
    list: ViewList,
) {
    add("list", at)
    val operation = contract.operations[list.operation]
    val unpaged = operation?.list == null && operation?.outputList == true
    if (unpaged) {
        add("list.unpaged", at / ContractKeys.OPERATION)
    }

    chips(contract, at, list)
    if (list.where.isNotEmpty()) {
        add("list.where", at / ContractKeys.WHERE)
    }

    list.actions.forEach { (key, declaration) ->
        add("list.action", at / ContractKeys.ACTIONS / key)
        action(at / ContractKeys.ACTIONS / key, declaration)
    }

    list.open?.let { add("link", at / ContractKeys.OPEN) }
}

/** Adds `list.chips` for each column of a list whose path crosses a collection. */
private fun RequirementCollector.chips(
    contract: Contract,
    at: Pointer,
    list: ViewList,
) {
    val types = ContractTypes(contract)
    val row = contract.operations[list.operation]?.outputType
    list.columns.forEachIndexed { index, column ->
        if (row != null && types.resolvePath(row, column)?.crossesCollection == true) {
            add("list.chips", at / ContractKeys.COLUMNS / index)
        }
    }
}

/**
 * Adds a form that submits through the operation [name].
 *
 * The operation can add more capabilities:
 * - a precondition adds `versioned-edit`
 * - an input with a binary property adds `file`
 * - a batch operation adds `batch`
 */
private fun RequirementCollector.form(
    contract: Contract,
    at: Pointer,
    name: String,
) {
    add("form", at)
    val operation = contract.operations[name] ?: return
    if (operation.precondition != null) {
        add("versioned-edit", at)
    }

    if (operation.input?.let { contract.carriesBinary(it) } == true) {
        add("file", at)
    }

    if (operation.batch != null) {
        add("batch", at)
    }
}

private fun RequirementCollector.action(
    at: Pointer,
    action: ViewAction,
) {
    add("action", at)
    if (action.values.isNotEmpty()) {
        add("action.values", at / ContractKeys.VALUES)
    }

    if (action.visibleWhen.isNotEmpty() || action.enabledWhen.isNotEmpty()) {
        add("condition", at)
    }
}

private fun RequirementCollector.field(
    contract: Contract,
    at: Pointer,
    field: ViewField,
) {
    field.edit?.let { form(contract, at / ContractKeys.EDIT, it) }
    if (field.partial) {
        add("partial-edit", at / ContractKeys.PARTIAL)
    }

    appearance(at, field)
}

/** Adds the capabilities for the component, conditions, link and options of a field. */
private fun RequirementCollector.appearance(
    at: Pointer,
    field: ViewField,
) {
    if (field.component == ContractValues.CUSTOM) {
        add("custom-field", at / ContractKeys.COMPONENT)
    }

    if (field.visibleWhen.isNotEmpty() || field.enabledWhen.isNotEmpty()) {
        add("condition", at)
    }

    field.link?.let { add("link", at / ContractKeys.LINK) }
    field.options?.let { add("options", at / ContractKeys.OPTIONS) }
}

/**
 * Adds the capabilities that belong to a view as a whole.
 *
 * These are its slots, its replacement by a custom screen, and the events that refresh it.
 */
private fun RequirementCollector.screen(
    at: Pointer,
    view: View,
) {
    if (view.slots.isNotEmpty()) {
        add("slot", at / ContractKeys.SLOTS)
    }

    if (view.replaceable) {
        add("screen-replacement", at / ContractKeys.REPLACEABLE)
    }

    if (view.refreshOn.isNotEmpty()) {
        add("live", at / ContractKeys.REFRESH_ON)
    }
}
