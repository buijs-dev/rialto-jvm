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

package dev.buijs.rialto.core.sources

import java.nio.file.Path
import kotlin.io.path.readText

/** The tables read so far, by lower-case name. */
private typealias Tables = MutableMap<String, Columns>

/** The columns of one table, by lower-case name, in declaration order. */
private typealias Columns = MutableMap<String, SqlColumn>

/** The words a table constraint (or `LIKE`) starts with: a definition that starts with one is no column. */
private val CONSTRAINT_START =
    setOf("primary", "foreign", "unique", "check", "constraint", "exclude", "like")

/** The words that end the type in a column definition: the first column constraint. */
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

/** What Windows editors write before the text of a file. */
private const val BYTE_ORDER_MARK = "\uFEFF"

/** The serial types: a column of one is not null and has a default. */
private val SERIAL =
    setOf("serial", "bigserial", "smallserial", "serial4", "serial8", "serial2")

/**
 * A column of an SQL table.
 *
 * @property type the type name in lower case without length or precision, such as `varchar` or
 *   `timestamp with time zone`
 * @property notNull whether the column is `NOT NULL`, also implied by a primary key, identity or serial type
 * @property hasDefault true for a `DEFAULT`, a generated column, and an identity or serial column
 */
data class SqlColumn(
    val name: String,
    val type: String,
    val notNull: Boolean = false,
    val primaryKey: Boolean = false,
    val hasDefault: Boolean = false,
) {
    /** Whether the column accepts null: it is neither `NOT NULL` nor part of the primary key. */
    val acceptsNull: Boolean get() = !notNull && !primaryKey
}

/** A table of an SQL schema, its columns by lower-case name in declaration order. */
data class SqlTable(
    val name: String,
    val columns: Map<String, SqlColumn>,
)

/**
 * Reads the tables that result from running SQL statements in order (K1.9), without a database.
 *
 * It applies `CREATE TABLE`, the `ALTER TABLE` actions on columns, the primary key and the table name, and
 * `DROP TABLE`; every other statement is skipped. Names are compared in lower case without schema or quotes. The SQL
 * is that of PostgreSQL.
 *
 * The persistence profile maps entities onto tables and columns, and the contract refers to those as
 * `<source>#table.column`. To check such a reference, and the type and nullability of a column, the tooling needs the
 * schema without a database: this is a small reader of the DDL found in migrations, not a full SQL parser.
 */
object SqlSchema {
    private val lexer = SqlLexer(SqlDialect.POSTGRESQL)

    /**
     * Returns the tables after running [sql], by lower-case name.
     *
     * @throws IllegalArgumentException when a parenthesis, text, quoted name, body or comment in it does not end
     */
    fun read(sql: String): Map<String, SqlTable> = linkedMapOf<String, Columns>().also { run(it, sql) }.asTables()

    /**
     * Returns the tables after running each of [files] in order, by lower-case name.
     *
     * Each file is lexed on its own: nothing a file ends or starts with changes how another is read.
     *
     * @throws IllegalArgumentException as [read], with the name of the file
     */
    internal fun read(files: List<Path>): Map<String, SqlTable> {
        val tables = linkedMapOf<String, Columns>()
        files.forEach { file ->
            try {
                run(tables, file.readText())
            } catch (e: UnreadableSql) {
                throw UnreadableSql("${file.fileName}: ${e.message}")
            }
        }

        return tables.asTables()
    }

    /** Applies the statements of [script], which may start with a byte order mark, to [tables]. */
    private fun run(
        tables: Tables,
        script: String,
    ) = lexer.statements(script.removePrefix(BYTE_ORDER_MARK)).forEach { applyStatement(tables, lexer.tokens(it)) }

    private fun Tables.asTables(): Map<String, SqlTable> =
        mapValues { (name, columns) -> SqlTable(name, columns.toMap()) }

    private fun applyStatement(
        tables: Tables,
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
        tables: Tables,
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
        val name = lexer.identifier(words.next() ?: return)
        val body = words.next()?.takeIf { it.startsWith("(") } ?: return
        if (ifNotExists && name in tables) {
            return
        }

        val columns = linkedMapOf<String, SqlColumn>()
        val primaryKey = mutableListOf<String>()
        lexer.split(body.substring(1, body.length - 1)).forEach { definition ->
            // A definition is never blank: split leaves those out.
            val parts = lexer.tokens(definition)
            if (parts.first().lowercase() in CONSTRAINT_START) {
                primaryKey += primaryKeyOf(parts).orEmpty()
            } else {
                column(parts)?.let { columns[it.name] = it }
            }
        }

        // A table constraint may stand before the columns it names, so it is applied once every column is read.
        primaryKey.forEach { columns.markPrimaryKey(it) }

        tables[name] = columns
    }

    private fun alterTable(
        tables: Tables,
        words: Words,
    ) {
        words.skip("if", "exists")
        words.skip("only")
        val name = lexer.identifier(words.next() ?: return)
        // RENAME TO renames the table itself; it is not combined with other actions.
        if (words.accept("rename", "to")) {
            val renamed = lexer.identifier(words.next() ?: return)
            tables.remove(name)?.let { tables[renamed] = it }

            return
        }

        val rest = words.rest()
        val columns = tables[name] ?: return
        lexer.split(rest.joinToString(" ")).forEach { action ->
            alterAction(columns, Words(lexer.tokens(action)))
        }
    }

    private fun alterAction(
        columns: Columns,
        words: Words,
    ) {
        when {
            words.accept("add") -> {
                val parts = words.rest()
                if (parts.isEmpty()) {
                    return
                }

                if (parts.first().lowercase() in CONSTRAINT_START) {
                    primaryKeyOf(parts)?.forEach { columns.markPrimaryKey(it) }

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
        tables: Tables,
        words: Words,
    ) {
        words.skip("if", "exists")
        // DROP TABLE a, b [CASCADE]: the names are separated by commas.
        lexer.split(words.rest().joinToString(" ")).forEach { name ->
            tables.remove(lexer.identifier(lexer.tokens(name).first()))
        }
    }

    /** Reads a column definition from its tokens: name, type and the column constraints after the type. */
    private fun column(parts: List<String>): SqlColumn? {
        if (parts.size < 2) {
            return null
        }

        val name = lexer.identifier(parts.first())
        val typeEnd =
            (1 until parts.size).firstOrNull { parts[it].lowercase() in COLUMN_CONSTRAINT }
                ?: parts.size
        val type = typeName(parts.subList(1, typeEnd))
        val constraints = Words(parts.subList(typeEnd, parts.size))

        var notNull = type in SERIAL
        var primaryKey = false
        var hasDefault = type in SERIAL
        while (!constraints.done) {
            when {
                constraints.accept("not", "null") -> {
                    notNull = true
                }
                constraints.accept("primary", "key") -> {
                    primaryKey = true
                    notNull = true
                }
                constraints.accept("default") -> {
                    hasDefault = true
                }
                constraints.accept("generated") -> {
                    hasDefault = true
                    // An identity column is never null; a generated (expression) column can be.
                    if (constraints.rest().any { it.lowercase() == "identity" }) {
                        notNull = true
                    }
                }
                else -> {
                    constraints.next()
                }
            }
        }

        return SqlColumn(name, type, notNull, primaryKey, hasDefault)
    }

    /** Returns the type name of [parts] in lower case, without its length, precision, `USING` clause or constraints. */
    private fun typeName(parts: List<String>): String =
        parts
            .takeWhile { it.lowercase() != "using" && it.lowercase() !in COLUMN_CONSTRAINT }
            .filterNot { it.startsWith("(") }
            .joinToString(" ") { it.lowercase() }
            .replace(" [", "[")

    /** Returns the columns of a `PRIMARY KEY (...)` table constraint, optionally named, or null for any other one. */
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

    private fun Columns.markPrimaryKey(name: String) {
        this[name]?.let { this[name] = it.copy(primaryKey = true, notNull = true) }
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

    /** Passes over [keywords] when they come next: an optional part of a statement. */
    fun skip(vararg keywords: String) {
        accept(*keywords)
    }

    /** Consumes [keywords] when the next tokens are exactly these, in order. */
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
