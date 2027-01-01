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

package dev.buijs.rialto.core.sources.sql

import dev.buijs.rialto.core.sources.api.SqlColumn
import dev.buijs.rialto.core.sources.api.SqlTable

/** The columns of one table by lower-case name, in declaration order. A renamed column moves to the end. */
internal typealias SqlColumns = MutableMap<String, SqlColumn>

/**
 * The name of a table as a statement writes it, in lower case and without quotes.
 *
 * @property schema the SQL schema before the name, or null when the statement does not write one
 */
internal data class SqlName(
    val schema: String?,
    val name: String,
) {
    override fun toString(): String = listOfNotNull(schema, name).joinToString(".")
}

/**
 * The tables that the statements of a script have made so far, each in its own SQL schema.
 *
 * A table without a schema is in `public`, unless a setting of the database says otherwise. The script does not always
 * show that setting. That is why a name that fits exactly one table finds it, also when only one of both has a schema.
 */
internal class SqlTables {
    private val tables = linkedMapOf<SqlName, SqlColumns>()

    /**
     * Returns the table that a statement means by [name], or null when there is none, or more than one.
     *
     * @param optional whether the statement has `IF EXISTS`. The table may then be missing, so only one in the same
     *   schema counts.
     */
    fun find(
        name: SqlName,
        optional: Boolean,
    ): SqlName? = inSchema(name) ?: if (optional) null else only(name)

    /** Returns the table [name] in the schema that it names, or in `public` when it names none. */
    fun inSchema(name: SqlName): SqlName? = named(name).find { schemaOf(it) == schemaOf(name) }

    /** Returns the only table that can be [name] when the schema of one of both is not written. */
    private fun only(name: SqlName): SqlName? = named(name).singleOrNull { it.schema == null || name.schema == null }

    private fun named(name: SqlName): List<SqlName> = tables.keys.filter { it.name == name.name }

    /** Returns the columns of the table [name], which [find] returned. */
    fun columns(name: SqlName): SqlColumns = tables.getValue(name)

    /** Adds the table [name], instead of the one that has the same name in the same schema. */
    fun create(
        name: SqlName,
        columns: SqlColumns,
    ) {
        inSchema(name)?.let(::drop)
        tables[name] = columns
    }

    /** Removes the table [name], which [find] returned. */
    fun drop(name: SqlName) {
        tables.remove(name)
    }

    /** Gives the table [from], which [find] returned, the name [to]. */
    fun rename(
        from: SqlName,
        to: SqlName,
    ) {
        val columns = columns(from)
        drop(from)
        create(to, columns)
    }

    /** Returns the tables as a contract can name them, which is without their schema. */
    fun read(): SqlSchema.Tables {
        val named = tables.keys.groupBy { it.name }
        val (single, several) = named.entries.partition { it.value.size == 1 }
        return SqlSchema.Tables(
            tables = single.associate { (name, keys) -> name to SqlTable(name, columns(keys.single()).toMap()) },
            ambiguous = several.associate { (name, keys) -> name to keys.map(SqlName::toString) },
        )
    }

    private fun schemaOf(name: SqlName): String = name.schema ?: PUBLIC

    private companion object {
        /** The schema of a table whose statement does not write one, as PostgreSQL has it by default. */
        const val PUBLIC = "public"
    }
}
