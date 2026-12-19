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

import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.api.model.StorageBlob
import dev.buijs.rialto.core.api.model.StorageChild
import dev.buijs.rialto.core.api.model.StorageColumn
import dev.buijs.rialto.core.api.model.StorageDelete
import dev.buijs.rialto.core.api.model.StorageLink
import dev.buijs.rialto.core.api.model.StorageUnion
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.api.model.TypeExpression
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.validation.Pointer

private const val PARENT_KEY = "parentKey"

/**
 * Returns the references of the `storage` section.
 *
 * Each storage, and each variant of a union in it, must be named after a declared type, and its table and every
 * column it names must exist in the SQL source: plain and joined columns, the keys and order of children and links,
 * the version, soft-delete and storage-key columns, and the columns of blobs.
 */
internal fun Contract.storageReferences(): List<Reference> =
    collectReferences {
        storage.forEach { (name, storage) ->
            val at = Pointer.of(ContractKeys.STORAGE, name)
            val table = storage.table
            type(name, at)
            table(table, at / ContractKeys.TABLE)

            storage.columns.forEach { (property, column) ->
                columnRef(table, column, at / ContractKeys.COLUMNS / property)
            }

            storage.children.forEach { (property, child) ->
                child(table, child, targetTableOf(name, property), at / ContractKeys.CHILDREN / property)
            }

            storage.links.forEach { (property, link) ->
                link(link, targetTableOf(name, property), at / ContractKeys.LINKS / property)
            }

            column(table, storage.version, at / ContractKeys.VERSION)
            softDelete(table, storage.delete, at / ContractKeys.DELETE)
            column(table, storage.storageKey, at / ContractKeys.STORAGE_KEY)

            storage.union?.let { union(it, at / ContractKeys.UNION) }

            storage.blobs.forEach { (property, blob) ->
                blob(table, blob, at / ContractKeys.BLOBS / property)
            }
        }
    }

/**
 * Adds the columns a property's [column] names in [table], directly or through one or more joins.
 *
 * For a join, the join column is one of [table] and the key one of the joined table; along a join path, each step's
 * column is one of the table before it and the key one of the last table.
 */
private fun ReferenceCollector.columnRef(
    table: String,
    column: StorageColumn,
    at: Pointer,
) {
    when (column) {
        is StorageColumn.Plain -> {
            column(table, column.column, at)
        }
        is StorageColumn.Join -> {
            column(table, column.join, at / ContractKeys.JOIN)
            column(column.table, column.key, at / ContractKeys.KEY)
        }
        is StorageColumn.JoinPath -> {
            // Each step's column is one of the table before it (P2.11).
            var previous = table
            column.steps.forEachIndexed { index, step ->
                column(previous, step.column, at / ContractKeys.JOIN / index / ContractKeys.COLUMN)
                previous = step.table
            }

            column(previous, column.key, at / ContractKeys.KEY)
        }
    }
}

/**
 * Adds the columns of an owned child (P4.4, P4.13).
 *
 * The key the owner holds is a column of the owner's [table]; the parent key and the position are columns of the
 * [childTable], and are skipped when the child's type has no storage.
 */
private fun ReferenceCollector.child(
    table: String,
    child: StorageChild,
    childTable: String?,
    at: Pointer,
) {
    column(table, child.ownerKey, at / ContractKeys.OWNER_KEY)
    if (childTable != null) {
        column(childTable, child.parentKey, at / PARENT_KEY)
        column(childTable, child.order, at / ContractKeys.ORDER)
    }
}

/** Adds each variant of [union] with a table of its own as a type, and its table (K1.13). */
private fun ReferenceCollector.union(
    union: StorageUnion,
    at: Pointer,
) = union.variants.forEach { (variant, stored) ->
    val stands = at / ContractKeys.VARIANTS / variant
    type(variant, stands)
    table(stored.getValue(ContractKeys.TABLE), stands / ContractKeys.TABLE)
}

/**
 * Adds the table and columns of a to-many reference.
 *
 * With a link table, the owner key, target key and position are columns of that table (P4.13). Without one the link
 * is read-only and its owner key is a foreign key in the [targetTable] (P4.11), skipped when the target is not stored.
 */
private fun ReferenceCollector.link(
    link: StorageLink,
    targetTable: String?,
    at: Pointer,
) {
    val linkTable = link.table
    if (linkTable == null) {
        // Read-only: the foreign key is a column of the target's table (P4.11).
        if (targetTable != null) {
            column(targetTable, link.ownerKey, at / ContractKeys.OWNER_KEY)
        }

        return
    }

    table(linkTable, at / ContractKeys.TABLE)
    column(linkTable, link.ownerKey, at / ContractKeys.OWNER_KEY)
    column(linkTable, link.targetKey, at / ContractKeys.TARGET_KEY)
    // The position column is one of the link table (P4.13).
    column(linkTable, link.order, at / ContractKeys.ORDER)
}

/** Adds the soft-delete marker and the column of who deleted, as columns of [table] (P6.1, P6.10). */
private fun ReferenceCollector.softDelete(
    table: String,
    delete: StorageDelete?,
    at: Pointer,
) {
    if (delete is StorageDelete.Soft) {
        column(table, delete.soft, at / ContractKeys.SOFT)
        column(table, delete.by, at / ContractKeys.BY)
    }
}

/** Adds the key and metadata columns of a blob, as columns of [table] (P7.1). */
private fun ReferenceCollector.blob(
    table: String,
    blob: StorageBlob,
    at: Pointer,
) {
    column(table, blob.key, at / ContractKeys.KEY)
    column(table, blob.mediaType, at / ContractKeys.MEDIA_TYPE)
    column(table, blob.size, at / ContractKeys.SIZE)
    column(table, blob.sha256, at / ContractKeys.SHA256)
}

/**
 * Returns the table of the type that [property] of the entity [owner] refers to, or null when that type is not stored.
 *
 * For a collection this is the type of one element or map value, so for `map<Size, Line>` the table of `Line`.
 */
private fun Contract.targetTableOf(
    owner: String,
    property: String,
): String? {
    val type = (types[owner] as? TypeDecl.Entity)?.properties?.get(property)?.type ?: return null
    val target = TypeExpression.parse(type)?.single as? TypeExpression.Named ?: return null
    return storage[target.name]?.table
}
