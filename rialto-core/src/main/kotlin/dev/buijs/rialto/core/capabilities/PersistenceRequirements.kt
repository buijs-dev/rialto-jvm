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

import dev.buijs.rialto.core.model.ColumnRef
import dev.buijs.rialto.core.model.Command
import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.DeleteMode
import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.Storage
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.UpdateStrategy
import dev.buijs.rialto.core.model.Values
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/** Finds the persistence capabilities of the storage section and of the commands on stored types. */
internal fun persistenceRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.PERSISTENCE) {
        contract.storage.forEach { (name, storage) -> storage(contract, name, storage) }
        commands(contract)
    }

/** Adds the capabilities of the storage of the type [name]. */
private fun Found.storage(
    contract: Contract,
    name: String,
    storage: Storage,
) {
    val at = Pointer.of(Keys.STORAGE, name)
    add("read", at)
    if (storage.union != null) {
        add("union", at / Keys.UNION)
    }

    if (storage.blobs.isNotEmpty()) {
        add("blob", at / Keys.BLOBS)
    }

    val type = contract.types[name] as? TypeDecl.Entity
    if (type != null && type.identity.size > 1) {
        add("composite-key", Pointer.of(Keys.TYPES, name, Keys.IDENTITY))
    }

    columns(ContractTypes(contract), name, storage)
    collections(at, storage)
    writes(at, storage)
}

/** Adds the joins among the columns of the stored type [name]. */
private fun Found.columns(
    types: ContractTypes,
    name: String,
    storage: Storage,
) {
    val at = Pointer.of(Keys.STORAGE, name) / Keys.COLUMNS
    storage.columns.forEach { (property, column) ->
        when (column) {
            is ColumnRef.JoinPath -> add("join.path", at / property)
            is ColumnRef.Join -> join(at, property, types.resolvePath(name, property)?.property)
            is ColumnRef.Plain -> Unit
        }
    }
}

/**
 * Adds one join column.
 *
 * A join on a property without a relation stores the id of a value (`join.value`, P2.12). Any other join, also one
 * whose property does not resolve, is a `reference`.
 */
private fun Found.join(
    at: Pointer,
    property: String,
    declaration: Property?,
) {
    if (declaration != null && declaration.relation == null) {
        add("join.value", at / property)
    } else {
        add("reference", at / property)
    }
}

/**
 * Adds what a stored type keeps beside its columns: counts, links and owned children, and their order.
 *
 * Children or links make one write of the type span several writes, so they also need `atomic-multi-write`.
 */
private fun Found.collections(
    at: Pointer,
    storage: Storage,
) {
    if (storage.computed.isNotEmpty()) {
        add("computed.count", at / Keys.COMPUTED)
    }

    if (storage.links.isNotEmpty()) {
        add("managed-link", at / Keys.LINKS)
    }

    orders(at, storage)
    children(at / Keys.CHILDREN, storage)
    if (storage.children.isNotEmpty() || storage.links.isNotEmpty()) {
        add("atomic-multi-write", at)
    }
}

/** Adds the owned children of a stored type and how each is reconciled. */
private fun Found.children(
    at: Pointer,
    storage: Storage,
) {
    storage.children.forEach { (property, child) ->
        add("owned-child", at / property)
        val reconcile =
            if (child.reconcile == Values.REPLACE_ALL) {
                "reconcile.replace-all"
            } else {
                "reconcile.identity"
            }

        add(reconcile, at / property / Keys.RECONCILE)
    }
}

/** Adds how the owned children and links are ordered: by a position column or by their data (P4.13). */
private fun Found.orders(
    at: Pointer,
    storage: Storage,
) {
    val orders =
        storage.children.map { (property, child) ->
            Triple(at / Keys.CHILDREN / property, child.order, child.orderBy)
        } +
            storage.links.map { (property, link) ->
                Triple(at / Keys.LINKS / property, link.order, link.orderBy)
            }

    orders.forEach { (pointer, order, orderBy) ->
        if (order != null) {
            add("order.position", pointer / Keys.ORDER)
        }

        if (orderBy.isNotEmpty()) {
            add("order.data", pointer / Keys.ORDER_BY)
        }
    }
}

/** Adds how a stored type is written: with a version, with retries, and how it is deleted. */
private fun Found.writes(
    at: Pointer,
    storage: Storage,
) {
    if (storage.version != null) {
        add("optimistic-concurrency", at / Keys.VERSION)
    }

    if (storage.retry != null) {
        add("retry", at / Keys.RETRY)
    }

    when (storage.delete) {
        is DeleteMode.Physical -> add("delete.physical", at / Keys.DELETE)
        is DeleteMode.Soft -> add("delete.soft", at / Keys.DELETE)
        else -> Unit
    }
}

/** Adds the writes of the commands on a stored type: an insert, and a partial update. */
private fun Found.commands(contract: Contract) {
    contract.shapes.filterValues { it.source in contract.storage }.forEach { (name, shape) ->
        if (shape.command == Command.CREATE) {
            add("insert", Pointer.of(Keys.SHAPES, name))
        }

        if (shape.strategy == UpdateStrategy.MERGE_PATCH) {
            add("partial-update", Pointer.of(Keys.SHAPES, name, Keys.STRATEGY))
        }
    }
}
