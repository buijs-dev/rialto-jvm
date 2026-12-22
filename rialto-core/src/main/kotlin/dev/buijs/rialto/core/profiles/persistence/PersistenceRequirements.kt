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

package dev.buijs.rialto.core.profiles.persistence

import dev.buijs.rialto.core.api.capabilities.Requirement
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.Property
import dev.buijs.rialto.core.api.model.ShapeCommand
import dev.buijs.rialto.core.api.model.ShapeUpdateStrategy
import dev.buijs.rialto.core.api.model.Storage
import dev.buijs.rialto.core.api.model.StorageColumn
import dev.buijs.rialto.core.api.model.StorageDelete
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.capabilities.Profiles
import dev.buijs.rialto.core.capabilities.RequirementCollector
import dev.buijs.rialto.core.capabilities.capabilities
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/** Finds the persistence capabilities of the storage section and of the commands on stored types. */
internal fun persistenceRequirements(contract: Contract): List<Requirement> =
    capabilities(Profiles.PERSISTENCE) {
        contract.storage.forEach { (name, storage) -> storage(contract, name, storage) }
        commands(contract)
    }

/** Adds the capabilities of the storage of the type [name]. */
private fun RequirementCollector.storage(
    contract: Contract,
    name: String,
    storage: Storage,
) {
    val at = Pointer.of(ContractKeys.STORAGE, name)
    add("read", at)
    if (storage.union != null) {
        add("union", at / ContractKeys.UNION)
    }

    if (storage.blobs.isNotEmpty()) {
        add("blob", at / ContractKeys.BLOBS)
    }

    val type = contract.types[name] as? TypeDecl.Entity
    if (type != null && type.identity.size > 1) {
        add("composite-key", Pointer.of(ContractKeys.TYPES, name, ContractKeys.IDENTITY))
    }

    columns(ContractTypes(contract), name, storage)
    collections(at, storage)
    writes(at, storage)
}

/** Adds the joins among the columns of the stored type [name]. */
private fun RequirementCollector.columns(
    types: ContractTypes,
    name: String,
    storage: Storage,
) {
    val at = Pointer.of(ContractKeys.STORAGE, name) / ContractKeys.COLUMNS
    storage.columns.forEach { (property, column) ->
        when (column) {
            is StorageColumn.JoinPath -> add("join.path", at / property)
            is StorageColumn.Join -> join(at, property, types.resolvePath(name, property)?.property)
            is StorageColumn.Plain -> Unit
        }
    }
}

/**
 * Adds the capability of one join column.
 *
 * A join on a property without a relation stores the id of a value and adds `join.value` (P2.12). Every other join adds
 * `reference`, also when its property does not resolve.
 */
private fun RequirementCollector.join(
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
 * Adds the capabilities for what a stored type keeps outside its own columns.
 *
 * These are counts, links and owned children, and the order of the links and children. A type with children or links is
 * written in several steps that must succeed together, so it also adds `atomic-multi-write`.
 */
private fun RequirementCollector.collections(
    at: Pointer,
    storage: Storage,
) {
    if (storage.computed.isNotEmpty()) {
        add("computed.count", at / ContractKeys.COMPUTED)
    }

    if (storage.links.isNotEmpty()) {
        add("managed-link", at / ContractKeys.LINKS)
    }

    orders(at, storage)
    children(at / ContractKeys.CHILDREN, storage)
    if (storage.children.isNotEmpty() || storage.links.isNotEmpty()) {
        add("atomic-multi-write", at)
    }
}

/** Adds the owned children of a stored type and how each is reconciled. */
private fun RequirementCollector.children(
    at: Pointer,
    storage: Storage,
) {
    storage.children.forEach { (property, child) ->
        add("owned-child", at / property)
        val reconcile =
            if (child.reconcile == ContractValues.REPLACE_ALL) {
                "reconcile.replace-all"
            } else {
                "reconcile.identity"
            }

        add(reconcile, at / property / ContractKeys.RECONCILE)
    }
}

/**
 * Adds how the owned children and links of a stored type are ordered (P4.13).
 *
 * They keep their order in a position column, or they are sorted by their data.
 */
private fun RequirementCollector.orders(
    at: Pointer,
    storage: Storage,
) {
    val orders =
        storage.children.map { (property, child) ->
            Triple(at / ContractKeys.CHILDREN / property, child.order, child.orderBy)
        } +
            storage.links.map { (property, link) ->
                Triple(at / ContractKeys.LINKS / property, link.order, link.orderBy)
            }

    orders.forEach { (pointer, order, orderBy) ->
        if (order != null) {
            add("order.position", pointer / ContractKeys.ORDER)
        }

        if (orderBy.isNotEmpty()) {
            add("order.data", pointer / ContractKeys.ORDER_BY)
        }
    }
}

/**
 * Adds how a stored type is written and deleted.
 *
 * Writes can check a version and can be retried. A delete is physical or soft, and a type that is not deleted adds
 * nothing.
 */
private fun RequirementCollector.writes(
    at: Pointer,
    storage: Storage,
) {
    if (storage.version != null) {
        add("optimistic-concurrency", at / ContractKeys.VERSION)
    }

    if (storage.retry != null) {
        add("retry", at / ContractKeys.RETRY)
    }

    when (storage.delete) {
        is StorageDelete.Physical -> add("delete.physical", at / ContractKeys.DELETE)
        is StorageDelete.Soft -> add("delete.soft", at / ContractKeys.DELETE)
        else -> Unit
    }
}

/** Adds the inserts and partial updates of the commands on stored types. */
private fun RequirementCollector.commands(contract: Contract) {
    contract.shapes.filterValues { it.source in contract.storage }.forEach { (name, shape) ->
        if (shape.command == ShapeCommand.CREATE) {
            add("insert", Pointer.of(ContractKeys.SHAPES, name))
        }

        if (shape.strategy == ShapeUpdateStrategy.MERGE_PATCH) {
            add("partial-update", Pointer.of(ContractKeys.SHAPES, name, ContractKeys.STRATEGY))
        }
    }
}
