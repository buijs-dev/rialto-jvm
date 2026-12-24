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
import java.nio.file.Path
import kotlin.io.path.readText

/** The words that start a table constraint or a `LIKE` clause. A definition that starts with one is not a column. */
private val CONSTRAINT_START =
    setOf("primary", "foreign", "unique", "check", "constraint", "like")

/** The word that starts an exclusion constraint. It can also be the name of a column. */
private const val EXCLUDE = "exclude"

/** The words that can start a column constraint. The first one in a column definition ends the type. */
private val COLUMN_CONSTRAINT =
    setOf(
        "not",
        "null",
        "primary",
        "default",
        "references",
        "check",
        "unique",
        "constraint",
        "generated",
        "collate",
    )

/** The byte order mark that Windows editors may write at the start of a file. */
private const val BYTE_ORDER_MARK = "\uFEFF"

/** The serial types. A column with such a type is not null and has a default. */
private val SERIAL =
    setOf("serial", "bigserial", "smallserial", "serial4", "serial8", "serial2")

/**
 * Works out which tables exist after a series of SQL statements, without running a database (K1.9).
 *
 * **Purpose.** The persistence profile maps entities to tables and columns, which a contract names as
 * `<source>#table.column`. The tooling needs the schema to check these references, and the type and nullability of each
 * column. This is a small reader for the DDL in migrations, not a full SQL parser.
 *
 * **Statements.** Only these statements have an effect, and any other statement is skipped:
 * - `CREATE TABLE`
 * - `ALTER TABLE`, for its columns, its primary key and its name
 * - `DROP TABLE`
 *
 * **Names.** They are compared in lower case, without quotes. A contract names a table without its SQL schema, so one
 * name in two schemas is ambiguous.
 *
 * **Dialect.** The SQL is that of PostgreSQL.
 */
internal object SqlSchema {
    private val lexer = SqlLexer(SqlDialect.POSTGRESQL)

    /**
     * The tables that exist after a script.
     *
     * @property tables the tables by lower-case name, without the ambiguous ones
     * @property ambiguous the tables of each name that is in more than one SQL schema, with their schema when it is known
     */
    class Tables(
        val tables: Map<String, SqlTable>,
        val ambiguous: Map<String, List<String>>,
    )

    /**
     * Returns the tables that exist after running [sql].
     *
     * @throws IllegalArgumentException when a parenthesis, bracket, text, quoted name, body or comment does not end.
     *   Also when a column definition does not start with a name, or has constraints but no type.
     */
    fun read(sql: String): Tables = SqlTables().also { run(it, sql) }.read()

    /**
     * Returns the tables that exist after running [files] in order.
     *
     * Each file is read on its own, so a last statement without a `;` does not run into the next file.
     *
     * @throws IllegalArgumentException when the SQL of a file cannot be read, with the name of that file in the message
     * @throws java.io.IOException when a file cannot be read
     */
    internal fun read(files: List<Path>): Tables {
        val tables = SqlTables()
        files.forEach { file ->
            try {
                run(tables, file.readText())
            } catch (e: SqlUnreadable) {
                throw SqlUnreadable("${file.fileName}: ${e.message}")
            }
        }

        return tables.read()
    }

    /** Applies the statements of [script] to [tables]. The script may start with a byte order mark. */
    private fun run(
        tables: SqlTables,
        script: String,
    ) = lexer.statements(script.removePrefix(BYTE_ORDER_MARK)).forEach { applyStatement(tables, lexer.tokens(it)) }

    private fun applyStatement(
        tables: SqlTables,
        tokens: List<String>,
    ) {
        val words = Words(tokens)
        when {
            words.accept("create") -> createTable(tables, words)
            words.accept("alter", "table") -> alterTable(tables, words)
            words.accept("drop", "table") -> dropTable(tables, words)
        }
    }

    private fun createTable(
        tables: SqlTables,
        words: Words,
    ) {
        // CREATE [GLOBAL | LOCAL] [TEMP | TEMPORARY | UNLOGGED] TABLE
        while (words.peek() in setOf("global", "local", "temp", "temporary", "unlogged")) {
            words.next()
        }

        if (!words.accept("table")) {
            return
        }

        val ifNotExists = words.accept("if", "not", "exists")
        val name = lexer.tableName(words.next() ?: return)
        val body = words.next()?.takeIf { it.startsWith("(") } ?: return
        if (ifNotExists && tables.inSchema(name) != null) {
            return
        }

        val columns = linkedMapOf<String, SqlColumn>()
        val primaryKey = mutableListOf<String>()
        lexer.split(body.substring(1, body.length - 1)).forEach { definition ->
            // A definition is never blank: split leaves those out.
            val parts = lexer.tokens(definition)
            if (isConstraint(parts)) {
                primaryKey += primaryKeyOf(parts).orEmpty()
            } else {
                column(parts)?.let { columns[it.name] = it }
            }
        }

        // A table constraint may stand before the columns it names, so it is applied once every column is read.
        columns.markPrimaryKey(primaryKey)

        tables.create(name, columns)
    }

    private fun alterTable(
        tables: SqlTables,
        words: Words,
    ) {
        val optional = words.accept("if", "exists")
        words.skip("only")
        val table = tables.find(lexer.tableName(words.next() ?: return), optional) ?: return
        // RENAME TO and SET SCHEMA change the table itself. They are not combined with other actions.
        when {
            words.accept("rename", "to") -> {
                words.next()?.let { tables.rename(table, table.copy(name = lexer.identifier(it))) }
            }
            words.accept("set", "schema") -> {
                words.next()?.let { tables.rename(table, table.copy(schema = lexer.identifier(it))) }
            }
            else -> {
                lexer.split(words.rest().joinToString(" ")).forEach { action ->
                    alterAction(tables.columns(table), Words(lexer.tokens(action)))
                }
            }
        }
    }

    private fun alterAction(
        columns: SqlColumns,
        words: Words,
    ) {
        when {
            words.accept("add") -> {
                val parts = words.rest()
                if (parts.isEmpty()) {
                    return
                }

                if (isConstraint(parts)) {
                    primaryKeyOf(parts)?.let { columns.replacePrimaryKey(it) }

                    return
                }

                val definition = Words(parts)
                definition.skip("column")
                val ifNotExists = definition.accept("if", "not", "exists")
                val column =
                    column(definition.rest())
                        ?: return

                if (ifNotExists && column.name in columns) {
                    return
                }

                columns[column.name] = column
                if (column.primaryKey) {
                    columns.replacePrimaryKey(listOf(column.name))
                }
            }
            words.accept("drop") -> {
                if (words.peek() == "constraint") {
                    return
                }

                words.skip("column")
                words.skip("if", "exists")
                columns.remove(lexer.identifier(words.next() ?: return))
            }
            words.accept("rename") -> {
                if (words.peek() == "constraint") {
                    return
                }

                words.skip("column")
                val from = lexer.identifier(words.next() ?: return)
                if (!words.accept("to")) {
                    return
                }

                val to = lexer.identifier(words.next() ?: return)
                columns.remove(from)?.let { columns[to] = it.copy(name = to) }
            }
            words.accept("alter") -> {
                words.skip("column")
                val name = lexer.identifier(words.next() ?: return)
                val column = columns[name] ?: return
                alterColumn(column, words)?.let { columns[name] = it }
            }
        }
    }

    private fun alterColumn(
        column: SqlColumn,
        words: Words,
    ): SqlColumn? =
        when {
            words.accept("set", "not", "null") -> {
                column.copy(notNull = true)
            }
            words.accept("drop", "not", "null") -> {
                column.copy(notNull = false)
            }
            words.accept("set", "default") -> {
                column.copy(hasDefault = true)
            }
            words.accept("drop", "default") -> {
                column.copy(hasDefault = false)
            }
            words.accept("drop", "identity") -> {
                column.copy(hasDefault = false)
            }
            words.accept("add", "generated") -> {
                column.copy(notNull = true, hasDefault = true)
            }
            words.accept("set", "data", "type") || words.accept("type") -> {
                column.copy(type = typeName(words.rest()))
            }
            else -> {
                null
            }
        }

    private fun dropTable(
        tables: SqlTables,
        words: Words,
    ) {
        val optional = words.accept("if", "exists")
        // DROP TABLE a, b [CASCADE]: the names are separated by commas.
        lexer.split(words.rest().joinToString(" ")).forEach { name ->
            tables.find(lexer.tableName(lexer.tokens(name).first()), optional)?.let(tables::drop)
        }
    }

    /**
     * Returns whether the definition in [parts] is a table constraint or a `LIKE` clause, not a column.
     *
     * A definition that starts with `exclude` can be either. It is a constraint only when `USING` or a parenthesis
     * follows.
     */
    private fun isConstraint(parts: List<String>): Boolean {
        val first = parts.first().lowercase()
        val second = parts.getOrElse(1) { "" }.lowercase()
        return if (first == EXCLUDE) second == "using" || second.startsWith("(") else first in CONSTRAINT_START
    }

    /**
     * Reads a column definition from [parts], its tokens.
     *
     * The tokens are the name, the type and then the column constraints. Returns null when there is only a name, or
     * nothing at all.
     *
     * @throws SqlUnreadable when [parts] does not start with a name, or has constraints but no type
     */
    private fun column(parts: List<String>): SqlColumn? {
        parts.take(1).filterNot(lexer::isName).forEach { throw SqlUnreadable("'$it' is not the name of a column") }

        if (parts.size < 2) {
            return null
        }

        val name = lexer.identifier(parts.first())
        val typeEnd =
            (1 until parts.size).firstOrNull { parts[it].lowercase() in COLUMN_CONSTRAINT }
                ?: parts.size
        if (typeEnd == 1) {
            throw SqlUnreadable("The column '$name' has no type")
        }

        val type = typeName(parts.subList(1, typeEnd))
        val serial = type in SERIAL
        return constrained(
            column = SqlColumn(name = name, type = type, notNull = serial, hasDefault = serial),
            constraints = Words(parts.subList(typeEnd, parts.size)),
        )
    }

    /** Returns [column] with its [constraints] applied, which are the tokens after its type. */
    private fun constrained(
        column: SqlColumn,
        constraints: Words,
    ): SqlColumn {
        var result = column
        while (!constraints.done) {
            when {
                constraints.accept("not", "null") -> {
                    result = result.copy(notNull = true)
                }
                constraints.accept("primary", "key") -> {
                    result = result.copy(primaryKey = true, notNull = true)
                }
                // The action of a foreign key, as in ON DELETE SET DEFAULT, gives the column no default.
                constraints.accept("set") -> {
                    constraints.next()
                }
                constraints.accept("default") -> {
                    result = result.copy(hasDefault = true)
                }
                constraints.accept("generated") -> {
                    result = result.copy(hasDefault = true)
                    constraints.skip("always")
                    constraints.skip("by", "default")
                    // An identity column is never null; a generated (expression) column can be.
                    if (constraints.accept("as", "identity")) {
                        result = result.copy(notNull = true)
                    }
                }
                else -> {
                    constraints.next()
                }
            }
        }

        return result
    }

    /** Returns the type name of [parts] in lower case, without its length, precision, `USING` clause or constraints. */
    private fun typeName(parts: List<String>): String =
        parts
            .takeWhile { it.lowercase() != "using" && it.lowercase() !in COLUMN_CONSTRAINT }
            .filterNot { it.startsWith("(") }
            .joinToString(" ") { it.lowercase() }
            .replace(" [", "[")

    /**
     * Returns the columns of a `PRIMARY KEY (...)` table constraint, or null for any other constraint.
     *
     * The constraint may have a name, as in `CONSTRAINT order_pk PRIMARY KEY (id)`.
     */
    private fun primaryKeyOf(parts: List<String>): List<String>? {
        val words = Words(parts)
        if (words.accept("constraint")) {
            words.next()
        }

        if (!words.accept("primary", "key")) {
            return null
        }

        val list = words.next()?.takeIf { it.startsWith("(") } ?: return null
        return lexer.split(list.substring(1, list.length - 1)).map { lexer.identifier(it.trim()) }
    }

    private fun SqlColumns.markPrimaryKey(names: List<String>) =
        names.forEach { name -> this[name]?.let { this[name] = it.copy(primaryKey = true, notNull = true) } }

    /**
     * Makes [names] the primary key, instead of the previous one.
     *
     * A table has only one primary key. A new one therefore means that the previous one was dropped.
     */
    private fun SqlColumns.replacePrimaryKey(names: List<String>) {
        replaceAll { _, column -> column.copy(primaryKey = false) }
        markPrimaryKey(names)
    }
}

/** A cursor over tokens, matching keywords case-insensitively. */
private class Words(
    private val tokens: List<String>,
) {
    private var index = 0

    val done: Boolean get() = index >= tokens.size

    fun peek(): String? = tokens.getOrNull(index)?.lowercase()

    fun next(): String? = tokens.getOrNull(index)?.also { index++ }

    fun rest(): List<String> = tokens.subList(minOf(index, tokens.size), tokens.size)

    /** Passes over [keywords], an optional part of a statement, when they come next. */
    fun skip(vararg keywords: String) {
        accept(*keywords)
    }

    /** Passes over [keywords] and returns true when they are exactly the next tokens, or else returns false. */
    fun accept(vararg keywords: String): Boolean {
        val matches =
            keywords.withIndex().all { (offset, keyword) ->
                tokens.getOrNull(index + offset)?.lowercase() == keyword
            }

        if (matches) {
            index += keywords.size
        }

        return matches
    }
}
