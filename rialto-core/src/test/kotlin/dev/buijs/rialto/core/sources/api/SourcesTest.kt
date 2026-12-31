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

import dev.buijs.rialto.core.contract.api.ContractValidator
import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import dev.buijs.rialto.core.diagnostics.api.valueOrFail
import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.io.api.relocatedPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.writeText

/**
 * Tests local sources and the references into them (K1.9).
 *
 * The sources are OpenAPI and AsyncAPI documents, SQL files and migrations. The tests also cover the dialect of a
 * `jsonschema` source (K1.14), undeclared successors, and how references and REST bindings are parsed.
 */
class SourcesTest {
    @TempDir
    lateinit var work: Path

    private val contract: Path get() = work.resolve("contract.rialto.yaml")

    private val api = "  api: {kind: openapi, path: api.json, version: 1.0.0, status: current}\n"

    private val db = "  db: {kind: sql, path: schema.sql, dialect: postgresql}\n"

    private val migrated = "  db: {kind: sql, path: 'db/*.sql', dialect: postgresql}\n"

    private val thing =
        "types:\n  Thing: {kind: entity, identity: [id], properties: {id: {type: uuid}}}\n"

    @Test
    fun `a source that does not exist or cannot be parsed is RIALTO-S001 at its path`() {
        // when
        val missing = validate(sources = api).single()

        // then
        assertThat(missing.code).isEqualTo(Code.SOURCE_UNREADABLE)
        assertThat(missing.message).isEqualTo("Source 'api' not found: api.json")
        assertThat(missing.location.pointer).isEqualTo("/sources/api/path")
        assertThat(missing.location.line).isEqualTo(4)

        // given
        file("api.json", "{ not json")

        // when
        val broken = validate(sources = api).single()

        // then
        assertThat(broken.code).isEqualTo(Code.SOURCE_UNREADABLE)
        assertThat(broken.message).isEqualTo(
            "Source 'api' cannot be read: Unexpected character ('n' (code 110)): " +
                "was expecting double-quote to start property name at line 1, column 3",
        )
    }

    @Test
    fun `a mistake in YAML is reported on one line, also in a document with an ampersand`() {
        // given: an ampersand can start an anchor, so the anchors are collected before the document is read
        val yaml = "  api: {kind: openapi, path: api.yaml, version: 1.0.0, status: current}\n"
        val messages =
            listOf("Plain", "Terms & more", "&title Terms").map { title ->
                file("api.yaml", "openapi: 3.1.0\ninfo:\n  title: $title\n  x: [1, 2\n  y: 3\n")
                validate(sources = yaml).single().message
            }

        // expect
        assertThat(messages.distinct()).containsExactly(
            "Source 'api' cannot be read: while parsing a flow sequence: " +
                "expected ',' or ']', but got : at line 5, column 4",
        )
    }

    @Test
    fun `a reference into a document resolves by JSON Pointer, else RIALTO-S002`() {
        // given
        file(
            "api.json",
            """{"openapi": "3.1.0", "components": {"schemas": {"Thing": {"type": "object", "properties": {"id": {}}}}}}""",
        )

        // when
        val resolved = validate(sources = api, rest = thing + mapping("api#/components/schemas/Thing"))
        val missing = validate(sources = api, rest = thing + mapping("api#/components/schemas/Other")).single()
        val document = load()
        val thingType =
            document.element("api#/components/schemas/Thing")!!.path("type").asString()

        // then
        assertThat(resolved).isEmpty()
        assertThat(missing.code).isEqualTo(Code.SOURCE_REFERENCE)
        assertThat(missing.message).isEqualTo("'/components/schemas/Other' does not exist in api.json")
        assertThat(missing.location.pointer).isEqualTo("/mappings/0/source")
        assertThat(thingType).isEqualTo("object")
        assertThat(document.element("db#thing")).isNull()
        assertThat(document.table("api#thing")).isNull()
    }

    @Test
    fun `a reference to an undeclared source is RIALTO-K004, and one to a source that did not load is not reported again`() {
        // given
        file("api.json", """{"openapi": "3.1.0"}""")

        // when
        val unknown = validate(sources = api, rest = thing + mapping("other#/x")).single()
        val notLoaded = validate(sources = db, rest = thing + storage("db#thing")).map { it.message }

        // then
        assertThat(unknown.code).isEqualTo(Code.UNRESOLVED_REFERENCE)
        assertThat(unknown.message).isEqualTo("Unknown source 'other' in 'other#/x'")
        assertThat(notLoaded).containsExactly("Source 'db' not found: schema.sql")
    }

    @Test
    fun `a reference into SQL names a table, or a table and a column, in any case`() {
        // given
        file("schema.sql", "CREATE TABLE Thing (Public_Id UUID PRIMARY KEY, name TEXT);")

        // when
        val resolved = validate(sources = db, rest = thing + storage("db#THING"))
        val table = validate(sources = db, rest = thing + storage("db#other")).first()
        val column =
            validate(
                sources = db,
                rest = thing + "storage:\n  Thing: {table: db#thing, columns: {id: missing}}\n",
            ).single()
        val sources = load()

        // then
        assertThat(resolved).isEmpty()
        assertThat(table.code).isEqualTo(Code.SOURCE_REFERENCE)
        assertThat(table.message).isEqualTo("'other' does not exist in schema.sql")
        assertThat(table.location.pointer).isEqualTo("/storage/Thing/table")
        assertThat(column.code).isEqualTo(Code.SOURCE_REFERENCE)
        assertThat(column.message).isEqualTo("'thing.missing' does not exist in schema.sql")
        assertThat(column.location.pointer).isEqualTo("/storage/Thing/columns/id")
        assertThat(sources.table("db#Thing")!!.columns.keys).containsExactly("public_id", "name")
        val columns = (sources.loaded["db"] as SourceContent.Sql).schema.mapValues { it.value.columns.keys }
        assertThat(columns).isEqualTo(mapOf("thing" to setOf("public_id", "name")))
    }

    @Test
    fun `a table in two schemas is ambiguous only when the contract names it (K1_2)`() {
        // given
        file(
            name = "schema.sql",
            text =
                """
                CREATE TABLE app.thing (public_id UUID PRIMARY KEY);
                CREATE TABLE audit.thing (public_id UUID PRIMARY KEY, at TIMESTAMP);
                CREATE TABLE other (public_id UUID PRIMARY KEY);
                """.trimIndent(),
        )
        val db = "  db: {kind: sql, path: schema.sql, dialect: postgresql}\n"

        // when
        val other = validate(sources = db, rest = thing + storage("db#other"))
        val found =
            validate(
                sources = db,
                rest = thing + "storage:\n  Thing: {table: db#Thing, columns: {id: public_id}}\n",
            )
        val sources = load()

        // then
        assertThat(other).isEmpty()
        assertThat(found.map { it.code }).containsOnly(Code.SOURCE_REFERENCE)
        assertThat(found.map { it.location.pointer })
            .containsExactly("/storage/Thing/table", "/storage/Thing/columns/id")
        assertThat(found.first().message).isEqualTo("'Thing' is in more than one SQL schema of schema.sql")
        assertThat(found.first().hint)
            .isEqualTo(
                "A reference cannot name an SQL schema, so leave all but one of these out of the source: " +
                    "app.thing, audit.thing",
            )
        assertThat(sources.table("db#thing")).isNull()
    }

    @Test
    fun `migrations are read in version order, the files without a version after them`() {
        // given
        file("db/V2__add.sql", "ALTER TABLE thing ADD COLUMN second TEXT;")
        file("db/V10__rename.sql", "ALTER TABLE thing RENAME COLUMN second TO tenth;")
        file("db/V1__create.sql", "CREATE TABLE thing (public_id UUID PRIMARY KEY)")
        file("db/V1_1__more.sql", "ALTER TABLE thing ADD COLUMN first TEXT;")
        // A timestamp as version is larger than an integer holds.
        file("db/V20261120120000__stamp.sql", "ALTER TABLE thing ADD COLUMN stamped TEXT;")
        file("db/nested/V3__nested.sql", "ALTER TABLE thing ADD COLUMN third TEXT;")
        file("db/b_repeatable.sql", "ALTER TABLE thing ADD COLUMN later TEXT;")
        file("db/a_repeatable.sql", "ALTER TABLE thing ADD COLUMN earlier TEXT;")
        file("db/notes.txt", "not sql")
        val source = "  db: {kind: sql, path: 'db/**/*.sql', dialect: postgresql}\n"

        // when
        val ordered = sqlMigrations(work, "db/**/*.sql").map { work.relativize(it).joinToString("/") }
        val diagnostics = validate(sources = source, rest = thing + storage("db#thing"))
        val sources = load()

        // then
        assertThat(ordered).containsExactly(
            "db/V1__create.sql",
            "db/V1_1__more.sql",
            "db/V2__add.sql",
            "db/nested/V3__nested.sql",
            "db/V10__rename.sql",
            "db/V20261120120000__stamp.sql",
            "db/a_repeatable.sql",
            "db/b_repeatable.sql",
        )
        assertThat(sqlMigrations(work, "db/*.sql")).hasSize(7)
        assertThat(sqlMigrations(work, "db/**")).hasSize(9)
        assertThat(sqlMigrations(work, "missing/*.sql")).isEmpty()
        assertThat(diagnostics).isEmpty()
        assertThat(sources.table("db#thing")!!.columns.keys)
            .containsExactly("public_id", "first", "third", "tenth", "stamped", "earlier", "later")
    }

    @Test
    fun `migrations of the same version are read in the order of their paths`() {
        // given
        listOf("V01__c.sql", "V1__b.sql", "V001__d.sql", "V1__a.sql").forEach { file("db/$it", "") }

        // when
        val ordered = sqlMigrations(work, "db/*.sql").map { it.fileName.toString() }

        // then
        assertThat(ordered).containsExactly("V001__d.sql", "V01__c.sql", "V1__a.sql", "V1__b.sql")
    }

    @Test
    fun `migrations of one version in several directories have one order on every platform`() {
        // given: a backslash, as in a path on Windows, comes after a capital, and a slash before it
        listOf("aB/V1__x.sql", "a/V1__x.sql", "a/x.sql", "aB/x.sql").forEach { file("db/$it", "") }

        // when
        val ordered = sqlMigrations(work, "db/**/*.sql").map { work.relativize(it).joinToString("/") }

        // then
        assertThat(ordered).containsExactly("db/a/V1__x.sql", "db/aB/V1__x.sql", "db/a/x.sql", "db/aB/x.sql")
    }

    @Test
    fun `a path over migrations finds the same files in the same order from every directory`() {
        // given
        listOf("a/V1__x.sql", "V01__z.sql", "V1__a.sql", "a/b.sql", "z.sql", "a/c/y.sql").forEach { file("db/$it", "") }
        val directories = listOf("db", "db/a", "db/a/c", "other/deeper").map { work.resolve(it) }
        val patterns = listOf("db/**/*.sql", "db/*.sql", "db/a/**", "d*/*.sql", "**/*.sql", "$work/db/**/*.sql")

        patterns.map { it.replace('\\', '/') }.forEach { pattern ->
            // when
            val found = sqlMigrations(work, pattern)

            // then
            assertThat(found).isNotEmpty()
            directories.forEach { directory ->
                val relocated = relocatedPath(pattern, work, directory)
                assertThat(sqlMigrations(directory, relocated)).describedAs(relocated).isEqualTo(found)
            }
        }
    }

    @Test
    fun `each migration is read on its own, whatever it ends or starts with`() {
        // given: a comment without a line break after it, and a byte order mark, as Windows editors write it
        file("db/V1__a.sql", "CREATE TABLE thing (public_id UUID) -- init")
        file("db/V2__b.sql", "\uFEFFALTER TABLE thing ADD COLUMN second TEXT")
        file("db/V3__c.sql", "ALTER TABLE thing ADD COLUMN third TEXT")
        file("schema.sql", "\uFEFFCREATE TABLE thing (public_id UUID);")

        // when
        val diagnostics = validate(sources = migrated + db.replace("db:", "file:"), rest = thing + storage("db#thing"))
        val sources = load()

        // then
        assertThat(diagnostics).isEmpty()
        assertThat(sources.table("db#thing")!!.columns.keys).containsExactly("public_id", "second", "third")
        assertThat(sources.table("file#thing")!!.columns.keys).containsExactly("public_id")
    }

    @Test
    fun `SQL with a part that does not end is RIALTO-S001, with the file and the line`() {
        // given
        file("db/V1__a.sql", "CREATE TABLE a (id INT);")
        file("db/V2__b.sql", "-- second\nCREATE TABLE b (")
        file("schema.sql", "SELECT 'x")

        // when
        val diagnostics = validate(sources = migrated + db.replace("db:", "file:"))

        // then
        assertThat(diagnostics.map { it.code }).containsOnly(Code.SOURCE_UNREADABLE)
        assertThat(diagnostics.map { it.message }).containsExactly(
            "Source 'db' cannot be read: V2__b.sql: The parenthesis that opens at line 2 does not end",
            "Source 'file' cannot be read: schema.sql: The text that opens at line 1 does not end",
        )
    }

    @Test
    fun `a migration, or a directory a migrations path walks, that cannot be read is RIALTO-S001`() {
        // given: a migration without read permission, and a directory below a `**` without it
        file("db/V1__a.sql", "create table a (id int);")
        file("deep/sub/V1__b.sql", "create table b (id int);")
        val migration = work.resolve("db/V1__a.sql").toFile()
        val directory = work.resolve("deep/sub").toFile()
        try {
            assumeTrue(migration.setReadable(false) && !migration.canRead())
            assumeTrue(directory.setReadable(false) && !directory.canRead())

            // when
            val diagnostics =
                validate(
                    sources =
                        "  db: {kind: sql, path: 'db/*.sql', dialect: postgresql}\n" +
                            "  deep: {kind: sql, path: 'deep/**/*.sql', dialect: postgresql}\n",
                )

            // then
            assertThat(diagnostics.map { it.code }).containsExactly(Code.SOURCE_UNREADABLE, Code.SOURCE_UNREADABLE)
            assertThat(diagnostics.map { it.message })
                .allMatch { it.matches(Regex("Source '(db|deep)' cannot be read: .+")) }
        } finally {
            migration.setReadable(true)
            directory.setReadable(true)
        }
    }

    @Test
    fun `migrations are found with a path that is not normalized, and in a directory that is a link`() {
        // given
        val directory = work.resolve("service/real").createDirectories()
        directory.resolve("V1__a.sql").writeText("create table a (id int);")
        work.resolve("service/link").createSymbolicLinkPointingTo(directory)
        val contracts = work.resolve("contracts").createDirectories()
        val found = listOf("V1__a.sql")

        // expect: a link is followed where the path names it, not where a star meets it
        assertThat(sqlMigrations(contracts, "../service/real/*.sql").map { it.fileName.toString() }).isEqualTo(found)
        assertThat(sqlMigrations(work, "./service/link/*.sql").map { it.fileName.toString() }).isEqualTo(found)
        assertThat(sqlMigrations(work, "service/link/**").map { it.fileName.toString() }).isEqualTo(found)
        assertThat(sqlMigrations(work, "s*/link/*.sql").map { it.fileName.toString() }).isEqualTo(found)
        assertThat(sqlMigrations(work, "service/l*/*.sql")).isEmpty()
        assertThat(sqlMigrations(work, "**/*.sql")).containsExactly(directory.resolve("V1__a.sql"))
    }

    @ParameterizedTest(name = "{0}, sql {1}")
    @CsvSource(
        value = [
            "https://x.example/V*.sql, true,  REMOTE",
            "db/V*.sql,                true,  MIGRATIONS",
            "db/schema.sql,            true,  FILE",
            "api*.json,                false, FILE",
        ],
    )
    fun `a source path is a URL, a pattern of migrations or a file`(
        path: String,
        sql: Boolean,
        expected: String,
    ) {
        // expect
        assertThat(SourcePath.of(path, sql).name).isEqualTo(expected)
    }

    @Test
    fun `a migrations path that matches no file is RIALTO-S001`() {
        // when
        val diagnostic =
            validate(
                sources = "  db: {kind: sql, path: 'db/*.sql', dialect: postgresql}\n",
            ).single()

        // then
        assertThat(diagnostic.code).isEqualTo(Code.SOURCE_UNREADABLE)
        assertThat(diagnostic.message).isEqualTo("Source 'db' matches no migration: db/*.sql")
        assertThat(diagnostic.location.pointer).isEqualTo("/sources/db/path")
    }

    @Test
    fun `a schema of another dialect is RIALTO-S008, which names the schema as it is written`() {
        // given
        val schema = "  schema: {kind: jsonschema, path: s.json, version: 1.0.0, status: current}\n"
        file("s.json", $$"""{"$schema": "http://json-schema.org/draft-04/schema#"}""")

        // when
        val other = validate(sources = schema).single()

        // then
        assertThat(other.code).isEqualTo(Code.SCHEMA_DIALECT)
        assertThat(other.location.pointer).isEqualTo("/sources/schema/path")
        assertThat(other.message).isEqualTo(
            $$"Source 'schema' names $schema 'http://json-schema.org/draft-04/schema#', which is not a supported dialect",
        )

        // given: a $schema that is no string
        file("s.json", $$"""{"$schema": 7}""")

        // when
        val number = validate(sources = schema).single()

        // then
        assertThat(number.message).isEqualTo($$"Source 'schema' names $schema 7, which is not a supported dialect")
    }

    @Test
    fun `a successor that is not a declared source is RIALTO-K004`() {
        // given
        file("api.json", """{"openapi": "3.1.0"}""")

        // when
        val diagnostic =
            validate(
                sources =
                    "  api: {kind: openapi, path: api.json, version: 1.0.0, status: deprecated, deprecated: " +
                        "'2026-01-01', successor: next}\n",
            ).single()

        // then
        assertThat(diagnostic.code).isEqualTo(Code.UNRESOLVED_REFERENCE)
        assertThat(diagnostic.message).isEqualTo("Unknown source 'next'")
        assertThat(diagnostic.location.pointer).isEqualTo("/sources/api/successor")
    }

    @Test
    fun `a reference into a source is its name and its location, for SQL a table and maybe a column`() {
        // expect
        assertThat(SourceRef.of("db#Orders.Id")).matches {
            it.source == "db" && it.location == "Orders.Id" && it.table == "orders" &&
                it.column == "id"
        }

        assertThat(SourceRef.of("db#orders").column).isNull()
        assertThat(SourceRef.of("api#/paths/~1a").location).isEqualTo("/paths/~1a")
    }

    @Test
    fun `a REST binding names an OpenAPI operation, a path and a method`() {
        // expect
        assertThat(OpenApiOperation.of("api#/paths/~1orders~1{orderId}/get"))
            .isEqualTo(OpenApiOperation("api", "/orders/{orderId}", "get"))

        assertThat(OpenApiOperation.of("api#paths/~1orders/get")).isNull()
        assertThat(OpenApiOperation.of("api#/paths/~1orders")).isNull()
        assertThat(OpenApiOperation.of("api#/channels/~1orders/get")).isNull()
        assertThat(OpenApiOperation.of("api#/paths/~1orders/parameters")).isNull()
    }

    private fun file(
        name: String,
        text: String,
    ) = work.resolve(name).also { it.parent.createDirectories() }.writeText(text)

    /** Validates a contract with [sources] and the [rest] of its sections. */
    private fun validate(
        sources: String,
        rest: String = "",
    ): List<Diagnostic> {
        contract.writeText(
            "rialto: '1.0.0'\ninfo: {name: x, version: 1.0.0}\nsources:\n$sources$rest",
        )
        return ContractValidator.validate(contract).diagnostics
    }

    /**
     * Returns the sources of the contract as last written.
     *
     * They are loaded without running the checks, so this also works for a contract with errors.
     */
    private fun load(): Sources {
        val document = LocatedDocument.read(contract)
        return Sources.load(ContractValidator.model(document).valueOrFail(), document)
    }

    private fun mapping(source: String) =
        "mappings:\n  - {source: '$source', target: Thing, direction: both, properties: {id: {source: id}}}\n"

    private fun storage(table: String) = "storage:\n  Thing: {table: '$table', columns: {id: public_id}}\n"
}
