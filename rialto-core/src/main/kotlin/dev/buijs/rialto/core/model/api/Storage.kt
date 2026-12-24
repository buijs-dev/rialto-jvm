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

package dev.buijs.rialto.core.model.api

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonValue
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.ContractValues
import tools.jackson.databind.JsonNode

/**
 * The column of a stored property.
 *
 * Most properties have a column in the table of their type ([Plain]). A property can also get its value from another
 * table, through one join ([Join]) or a join of two steps ([JoinPath]).
 */
public sealed class StorageColumn {
    /** A column in the table of the type itself. */
    public data class Plain(
        @get:JsonValue
        val column: String,
    ) : StorageColumn()

    /**
     * A value from another table, found by one join.
     *
     * @property join the column in the table of the type that holds the storage key of a row in [table]
     * @property key the column of [table] that holds the value
     */
    public data class Join(
        val join: String,
        val table: String,
        val key: String,
    ) : StorageColumn()

    /**
     * A join of two steps, for a value that is two tables away (P2.11).
     *
     * The [StorageJoinStep.column] of each step holds the storage key of a row in the table of that step.
     */
    public data class JoinPath(
        @get:JsonProperty(ContractKeys.JOIN)
        val steps: List<StorageJoinStep>,

        val key: String,
    ) : StorageColumn()

    public companion object {
        @JvmStatic
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public fun of(node: JsonNode): StorageColumn =
            if (node.isString) {
                Plain(node.asString())
            } else if (node.path(ContractKeys.JOIN).isArray) {
                JoinPath(
                    steps =
                        node.path(ContractKeys.JOIN).values().map {
                            StorageJoinStep(
                                column = it.path(ContractKeys.COLUMN).asString(),
                                table = it.path(ContractKeys.TABLE).asString(),
                            )
                        },
                    key = node.path(ContractKeys.KEY).asString(),
                )
            } else {
                Join(
                    join = node.path(ContractKeys.JOIN).asString(),
                    table = node.path(ContractKeys.TABLE).asString(),
                    key = node.path(ContractKeys.KEY).asString(),
                )
            }
    }
}

/** One step of a [StorageColumn.JoinPath], which follows [column] of the previous table to a row of [table]. */
public data class StorageJoinStep(
    val column: String,
    val table: String,
)

/**
 * A read-only value that is computed when the entity is read (P2.13).
 *
 * The value is the number of elements in the to-many property [count].
 */
public data class StorageComputed(
    val count: String,
)

/**
 * How a stored type is deleted.
 *
 * A contract writes `none` ([None]), `physical` ([Physical]) or an object with a marker column ([Soft]). When a
 * contract is read, any string other than `physical` becomes [None].
 */
public sealed class StorageDelete {
    /** Rows of the type are never deleted. */
    public data object None : StorageDelete()

    /** The row is removed from the table. */
    public data object Physical : StorageDelete()

    /**
     * Soft deletion, which marks a row as deleted instead of removing it (P6.10).
     *
     * @property soft the marker column
     * @property restore whether a deleted row can be restored
     * @property by the column of the actor who deleted the row, or null when the actor is not recorded
     */
    public data class Soft(
        val soft: String,
        val restore: Boolean = false,
        val by: String? = null,
    ) : StorageDelete()

    @JsonValue
    public fun json(): Any =
        when (this) {
            None -> {
                ContractValues.NONE
            }
            Physical -> {
                ContractValues.PHYSICAL
            }
            is Soft -> {
                listOfNotNull(
                    ContractKeys.SOFT to soft,
                    by?.let { ContractKeys.BY to it },
                    ContractKeys.RESTORE to restore,
                ).toMap()
            }
        }

    public companion object {
        @JvmStatic
        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public fun of(node: JsonNode): StorageDelete =
            when {
                node.isString && node.asString() == ContractValues.PHYSICAL -> {
                    Physical
                }
                node.isString -> {
                    None
                }
                else -> {
                    Soft(
                        soft = node.path(ContractKeys.SOFT).asString(),
                        restore = node.path(ContractKeys.RESTORE).asBoolean(false),
                        by = node.path(ContractKeys.BY).takeIf { it.isString }?.asString(),
                    )
                }
            }
    }
}

/**
 * The storage of an owned child (P4.4).
 *
 * With [parentKey], the child holds the key of its owner. With [ownerKey], the owner holds the key of its child, which
 * is only possible for a to-one child.
 *
 * A `list<T>` needs a declared order. Either the position column [order] keeps the order, or the list is sorted by
 * [orderBy] (P4.13).
 */
public data class StorageChild(
    val parentKey: String? = null,
    val reconcile: String? = null,
    val nullAs: String? = null,
    val onDelete: String? = null,
    val ownerKey: String? = null,
    /** The integer column that holds the position of each element (P4.14). */
    val order: String? = null,
    /** The sort order as entries `<property> asc|desc` over properties of the element type (P4.15). */
    val orderBy: List<String> = emptyList(),
)

/**
 * The storage of a to-many reference (P4.11).
 *
 * Usually the reference has a link [table] that holds the keys of owner and target. Without [table] and [targetKey],
 * the reference is read-only. It then uses the foreign key [ownerKey] in the table of the target (P4.12).
 *
 * A `list<T>` needs a declared order. Either the position column [order] of the link table keeps the order, or the list
 * is sorted by [orderBy] (P4.13).
 */
public data class StorageLink(
    val table: String? = null,
    val ownerKey: String,
    val targetKey: String? = null,
    val onDelete: String? = null,
    /** The integer column of the link table that holds the position of each element (P4.14). */
    val order: String? = null,
    /** The sort order as entries `<property> asc|desc` over properties of the element type (P4.15). */
    val orderBy: List<String> = emptyList(),
) {
    /** Whether the reference is read-only because it has no link [table] to write (P4.12). */
    @get:JsonIgnore
    val readOnly: Boolean get() = table == null
}

/**
 * A filter that limits which rows of a stored type are visible (P6.11).
 *
 * Every read and write of the type only reaches rows whose [column] holds the value of [source]. The source is `tenant`
 * for the verified tenant (S4.2), or `actor` for the verified actor (S4.1).
 */
public data class StorageScope(
    val column: String,
    val source: String,
)

/**
 * How often a write is tried again when another write changed the row in the meantime.
 *
 * @property attempts the number of attempts
 * @property idempotent whether the write can safely run more than once
 */
public data class StorageRetry(
    val attempts: Int,
    val idempotent: Boolean,
)

/**
 * How the variants of a union are stored.
 *
 * @property strategy `single-table` for one table with all variants, or `joined` for a table per variant
 * @property discriminator the column that tells which variant a row holds
 * @property variants per variant, its own table under the key `table`
 */
public data class StorageUnion(
    val strategy: String,
    val discriminator: String,
    val variants: Map<String, Map<String, String>> = emptyMap(),
)

/**
 * The storage of one type, declared under `storage` by the name of the type (persistence profile, P).
 *
 * [table] is the table in the SQL source, and [columns] holds the column of each property. The other properties
 * describe how children, links, versions, deletion and blobs are kept.
 */
public data class Storage(
    val table: String,
    val storageKey: String? = null,
    val columns: Map<String, StorageColumn> = emptyMap(),
    val version: String? = null,
    val generated: Map<String, String> = emptyMap(),
    /** Per property, the read-only count that is computed when the entity is read (P2.13). */
    val computed: Map<String, StorageComputed> = emptyMap(),
    val children: Map<String, StorageChild> = emptyMap(),
    val links: Map<String, StorageLink> = emptyMap(),
    val delete: StorageDelete? = null,
    /** Visibility filters, each with the source of its value (P6.11). */
    val scope: List<StorageScope> = emptyList(),
    val retry: StorageRetry? = null,
    val union: StorageUnion? = null,
    /** Per binary property, the blob store that keeps it and the columns of its key and metadata (P7). */
    val blobs: Map<String, StorageBlob> = emptyMap(),
    /** Lists of properties whose values are unique together (P3.6). */
    val unique: List<List<String>> = emptyList(),
)

/**
 * Where the content of a binary property is kept (P7).
 *
 * The content is in the blob store [store]. The other properties name columns, which hold the key of the content in that
 * store and its metadata.
 */
public data class StorageBlob(
    val store: String,
    val key: String,
    val mediaType: String? = null,
    val size: String? = null,
    val sha256: String? = null,
    val check: String? = null,
)
