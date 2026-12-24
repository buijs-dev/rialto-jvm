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
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.Storage
import dev.buijs.rialto.core.model.api.StorageBlob
import dev.buijs.rialto.core.model.api.StorageChild
import dev.buijs.rialto.core.model.api.StorageColumn
import dev.buijs.rialto.core.model.api.StorageDelete
import dev.buijs.rialto.core.model.api.StorageLink
import dev.buijs.rialto.core.model.api.StorageUnion
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Returns the references of the `storage` section.
 *
 * **Types.** Each storage must have the name of a declared type. So must each variant of a stored union.
 *
 * **Tables.** The table of each storage, variant and link must exist in the SQL source.
 *
 * **Columns.** Every column that a storage names must exist too:
 * - the columns of properties, including joined columns
 * - the keys and position columns of children and links
 * - the version, soft-delete and storage-key columns
 * - the columns of blobs
 * - the discriminator column of a union
 */
internal fun Contract.storageReferences(): List<Reference> =
    collectReferences {
        val types = ContractTypes(this@storageReferences)
        storage.forEach { (name, storage) ->
            val properties = types.propertiesOf(name).orEmpty()
            val at = Pointer.of(ContractKeys.STORAGE, name)
            val table = storage.table
            type(name, at)
            table(table, at / ContractKeys.TABLE)

            storage.columns.forEach { (property, column) ->
                columnRef(table, column, at / ContractKeys.COLUMNS / property)
            }

            storage.children.forEach { (property, child) ->
                child(table, child, targetTableOf(properties[property]), at / ContractKeys.CHILDREN / property)
            }

            storage.links.forEach { (property, link) ->
                link(link, targetTableOf(properties[property]), at / ContractKeys.LINKS / property)
            }

            column(table, storage.version, at / ContractKeys.VERSION)
            softDelete(table, storage.delete, at / ContractKeys.DELETE)
            column(table, storage.storageKey, at / ContractKeys.STORAGE_KEY)

            storage.union?.let { union(storage, it, at / ContractKeys.UNION) }

            storage.blobs.forEach { (property, blob) ->
                blob(table, blob, at / ContractKeys.BLOBS / property)
            }
        }
    }

/**
 * Adds the columns that the [column] of a property names, either in [table] or in the tables it joins.
 *
 * The column of a join belongs to [table], and its key belongs to the joined table. In a join path, the column of each
 * step belongs to the table of the step before it. The key belongs to the table of the last step (P2.11).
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
 * The owner key is a column of [table], the table of the owner. The parent key and the position are columns of
 * [childTable].
 *
 * @param childTable the table of the child, or null when its type is not stored, in which case its columns are skipped
 */
private fun ReferenceCollector.child(
    table: String,
    child: StorageChild,
    childTable: String?,
    at: Pointer,
) {
    column(table, child.ownerKey, at / ContractKeys.OWNER_KEY)
    if (childTable != null) {
        column(childTable, child.parentKey, at / ContractKeys.PARENT_KEY)
        column(childTable, child.order, at / ContractKeys.ORDER)
    }
}

/**
 * Adds the discriminator column of [union], and the type and the table of each variant (K1.13).
 *
 * The column is in the table of [storage], also when each variant has a table of its own (K1.2).
 */
private fun ReferenceCollector.union(
    storage: Storage,
    union: StorageUnion,
    at: Pointer,
) {
    column(storage.table, union.discriminator, at / ContractKeys.DISCRIMINATOR)
    union.variants.forEach { (variant, stored) ->
        val stands = at / ContractKeys.VARIANTS / variant
        type(variant, stands)
        table(stored.getValue(ContractKeys.TABLE), stands / ContractKeys.TABLE)
    }
}

/**
 * Adds the table and columns of a to-many reference.
 *
 * With a link table, the owner key, target key and position are columns of that table (P4.13). Without a link table,
 * the reference is read-only and the owner key is a foreign key in [targetTable] (P4.12).
 *
 * @param targetTable the table of the target, or null when the target is not stored, in which case that foreign key is
 *   skipped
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

/**
 * Adds the columns of a soft delete in [table] (P6.1, P6.10).
 *
 * These are the marker column and the column that holds who deleted the row. Any other kind of delete has no columns.
 */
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

/** Adds the columns in [table] that hold the key and metadata of a blob (P7.1). */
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
 * Returns the table of the type that [property] refers to.
 *
 * For a collection, that is the type of its elements or map values. For example: `map<Size, Line>` gives the table of
 * `Line`.
 *
 * @return the table, or null when there is no property, or when its type is not a named type or is not stored
 */
private fun Contract.targetTableOf(property: Property?): String? {
    val type = property?.type ?: return null
    val target = TypeExpression.parse(type)?.single as? TypeExpression.Named ?: return null
    return storage[target.name]?.table
}
