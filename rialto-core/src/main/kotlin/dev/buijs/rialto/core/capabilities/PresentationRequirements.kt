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

import dev.buijs.rialto.core.model.Action
import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Field
import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.ListView
import dev.buijs.rialto.core.model.Values
import dev.buijs.rialto.core.model.View
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Finds the presentation capabilities of the navigation and the views.
 *
 * `presentation.action.body` is not found here, because it depends on the request body in the OpenAPI document.
 */
internal fun presentationRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.PRESENTATION, Side.VIEW) {
        contract.navigation?.let { add("navigation.menu", Pointer.of(Keys.NAVIGATION)) }
        contract.views.forEach { (name, view) -> view(contract, Pointer.of(Keys.VIEWS, name), view) }
    }

private fun Found.view(
    contract: Contract,
    at: Pointer,
    view: View,
) {
    view.route?.let { add("navigation", at / Keys.ROUTE) }
    view.list?.let { list(contract, at / Keys.LIST, it) }
    if (view.load != null && view.list == null) {
        add("read-view", at / Keys.LOAD)
    }

    view.submit?.let { form(contract, at / Keys.SUBMIT, it) }
    if (view.tabs.isNotEmpty()) {
        add("tabs", at / Keys.TABS)
    }

    view.fields.forEach { (field, declaration) -> field(contract, at / Keys.FIELDS / field, declaration) }
    view.actions.forEach { (key, declaration) -> action(at / Keys.ACTIONS / key, declaration) }
    screen(at, view)
}

private fun Found.list(
    contract: Contract,
    at: Pointer,
    list: ListView,
) {
    add("list", at)
    val operation = contract.operations[list.operation]
    val unpaged = operation?.list == null && operation?.outputList == true
    if (unpaged) {
        add("list.unpaged", at / Keys.OPERATION)
    }

    chips(contract, at, list)
    if (list.where.isNotEmpty()) {
        add("list.where", at / Keys.WHERE)
    }

    list.actions.forEach { (key, declaration) ->
        add("list.action", at / Keys.ACTIONS / key)
        action(at / Keys.ACTIONS / key, declaration)
    }

    list.open?.let { add("link", at / Keys.OPEN) }
}

/** Adds `list.chips` for each column of a list whose path crosses a collection. */
private fun Found.chips(
    contract: Contract,
    at: Pointer,
    list: ListView,
) {
    val types = ContractTypes(contract)
    val row = contract.operations[list.operation]?.outputType
    list.columns.forEachIndexed { index, column ->
        if (row != null && types.resolvePath(row, column)?.crossesCollection == true) {
            add("list.chips", at / Keys.COLUMNS / index)
        }
    }
}

/**
 * Adds a form that submits through the operation [name].
 *
 * The operation also makes it a versioned edit when it has a precondition, a file upload when its input carries a
 * binary, and a batch form when it is a batch.
 */
private fun Found.form(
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

private fun Found.action(
    at: Pointer,
    action: Action,
) {
    add("action", at)
    if (action.values.isNotEmpty()) {
        add("action.values", at / Keys.VALUES)
    }

    if (action.visibleWhen.isNotEmpty() || action.enabledWhen.isNotEmpty()) {
        add("condition", at)
    }
}

private fun Found.field(
    contract: Contract,
    at: Pointer,
    field: Field,
) {
    field.edit?.let { form(contract, at / Keys.EDIT, it) }
    if (field.partial) {
        add("partial-edit", at / Keys.PARTIAL)
    }

    appearance(at, field)
}

/** Adds how a field shows: its component, its conditions, its link and its options. */
private fun Found.appearance(
    at: Pointer,
    field: Field,
) {
    if (field.component == Values.CUSTOM) {
        add("custom-field", at / Keys.COMPONENT)
    }

    if (field.visibleWhen.isNotEmpty() || field.enabledWhen.isNotEmpty()) {
        add("condition", at)
    }

    field.link?.let { add("link", at / Keys.LINK) }
    field.options?.let { add("options", at / Keys.OPTIONS) }
}

/** Adds what a view has as a whole: slots, a replacement, and events that refresh it. */
private fun Found.screen(
    at: Pointer,
    view: View,
) {
    if (view.slots.isNotEmpty()) {
        add("slot", at / Keys.SLOTS)
    }

    if (view.replaceable) {
        add("screen-replacement", at / Keys.REPLACEABLE)
    }

    if (view.refreshOn.isNotEmpty()) {
        add("live", at / Keys.REFRESH_ON)
    }
}
