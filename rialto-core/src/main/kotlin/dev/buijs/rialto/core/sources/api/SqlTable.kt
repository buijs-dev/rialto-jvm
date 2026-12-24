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

package dev.buijs.rialto.core.sources.api

/**
 * A column of an SQL table.
 *
 * @property type the type name in lower case without length or precision, such as `varchar` or
 *   `timestamp with time zone`
 * @property notNull whether the column is `NOT NULL`, also implied by a primary key, identity or serial type
 * @property hasDefault true for a `DEFAULT`, a generated column, and an identity or serial column
 */
public data class SqlColumn(
    val name: String,
    val type: String,
    val notNull: Boolean = false,
    val primaryKey: Boolean = false,
    val hasDefault: Boolean = false,
) {
    /** Whether the column accepts null, because it is neither `NOT NULL` nor part of the primary key. */
    internal val acceptsNull: Boolean get() = !notNull && !primaryKey
}

/**
 * A table of an SQL schema.
 *
 * @property columns the columns by lower-case name, in declaration order
 */
public data class SqlTable(
    val name: String,
    val columns: Map<String, SqlColumn>,
)
