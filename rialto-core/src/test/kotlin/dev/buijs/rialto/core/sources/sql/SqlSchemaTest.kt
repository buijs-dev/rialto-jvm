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
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class SqlSchemaTest {
    @Test
    fun `reads type names without length or precision, also of several words`() {
        // when
        val columns =
            columns(
                """
                CREATE TABLE public."T" (
                    a VARCHAR(40),
                    b character varying(10),
                    c DOUBLE PRECISION,
                    d numeric(8, 3),
                    e timestamp(3) with time zone,
                    f TEXT[],
                    g int COLLATE "C",
                    h VARCHAR(50)[]
                );
                """.trimIndent(),
            )

        // then
        assertThat(columns.mapValues { it.value.type }).containsExactlyEntriesOf(
            linkedMapOf(
                "a" to "varchar",
                "b" to "character varying",
                "c" to "double precision",
                "d" to "numeric",
                "e" to "timestamp with time zone",
                "f" to "text[]",
                "g" to "int",
                "h" to "varchar[]",
            ),
        )
    }

    @Test
    fun `a primary key constraint may stand before the columns it names`() {
        // when
        val columns = columns("CREATE TABLE t (PRIMARY KEY (id), id INT, name TEXT);")

        // then
        assertThat(columns.getValue("id")).matches { it.primaryKey && it.notNull }

        assertThat(columns.getValue("name")).matches { !it.primaryKey && !it.notNull }
    }

    @Test
    fun `reads not null, primary keys, defaults and generated columns`() {
        // when
        val columns =
            columns(
                """
                CREATE TABLE t (
                    id BIGINT GENERATED ALWAYS AS IDENTITY,
                    code TEXT NOT NULL DEFAULT 'x',
                    note TEXT NULL CHECK (note <> ''),
                    seq BIGSERIAL,
                    total INT GENERATED ALWAYS AS (1 + 1) STORED,
                    a INT,
                    b INT,
                    CONSTRAINT pk PRIMARY KEY (a, b)
                );
                """.trimIndent(),
            )

        // then
        assertThat(columns.getValue("id")).matches { it.notNull && it.hasDefault && !it.primaryKey }

        assertThat(columns.getValue("code")).matches { it.notNull && it.hasDefault }

        assertThat(columns.getValue("note")).matches { it.acceptsNull && !it.hasDefault }

        assertThat(columns.getValue("seq")).matches { it.notNull && it.hasDefault }

        assertThat(columns.getValue("total")).matches { it.acceptsNull && it.hasDefault }

        assertThat(columns.getValue("a")).matches { it.primaryKey && !it.acceptsNull }

        assertThat(columns.getValue("b").primaryKey).isTrue()
    }

    @Test
    fun `applies the alter table actions of later migrations in order (K1_9)`() {
        // given
        val sql =
            """
            CREATE TABLE t (id UUID PRIMARY KEY, a TEXT, b TEXT NOT NULL, c INT DEFAULT 1, d INT);
            ALTER TABLE t ADD COLUMN e TEXT NOT NULL, ADD f INT;
            ALTER TABLE IF EXISTS ONLY t ADD COLUMN IF NOT EXISTS a INT;
            ALTER TABLE t DROP COLUMN IF EXISTS d CASCADE;
            ALTER TABLE t RENAME COLUMN f TO g;
            ALTER TABLE t ALTER COLUMN a SET NOT NULL, ALTER b DROP NOT NULL;
            ALTER TABLE t ALTER COLUMN c DROP DEFAULT;
            ALTER TABLE t ALTER COLUMN e SET DEFAULT 'x';
            ALTER TABLE t ALTER COLUMN g TYPE BIGINT USING g::bigint;
            ALTER TABLE t ALTER COLUMN b SET DATA TYPE varchar(10);
            ALTER TABLE t ADD CONSTRAINT t_unique UNIQUE (a);
            ALTER TABLE t RENAME TO u;
            """.trimIndent()

        // when
        val tables = tablesOf(sql)
        val columns = columns(sql, "u")

        // then
        assertThat(tables).doesNotContainKey("t")
        assertThat(columns.keys).containsExactly("id", "a", "b", "c", "e", "g")
        assertThat(columns.getValue("a")).matches { it.type == "text" && it.notNull }

        assertThat(columns.getValue("b")).matches { it.type == "varchar" && it.acceptsNull }

        assertThat(columns.getValue("c").hasDefault).isFalse()
        assertThat(columns.getValue("e")).matches { it.notNull && it.hasDefault }

        assertThat(columns.getValue("g")).matches { it.name == "g" && it.type == "bigint" }
    }

    @Test
    fun `adds a primary key constraint and drops tables`() {
        // when
        val tables =
            tablesOf(
                """
                CREATE TABLE t (id UUID);
                ALTER TABLE t ADD CONSTRAINT t_pk PRIMARY KEY (id);
                CREATE TABLE a (id INT); CREATE TABLE b (id INT);
                DROP TABLE IF EXISTS a, b CASCADE;
                CREATE TABLE IF NOT EXISTS t (other INT);
                """.trimIndent(),
            )

        val id = tables.getValue("t").columns.getValue("id")

        // then
        assertThat(tables.keys).containsExactly("t")
        assertThat(id.primaryKey).isTrue()
    }

    @Test
    fun `skips comments, unknown statements and semicolons in strings and function bodies`() {
        // when
        val tables =
            tablesOf(
                """
                -- a comment; with a semicolon
                /* CREATE TABLE ghost (id INT); */
                CREATE EXTENSION IF NOT EXISTS citext;
                CREATE FUNCTION touch() RETURNS trigger AS $$
                BEGIN NEW.at := now(); RETURN NEW; END;
                $$ LANGUAGE plpgsql;
                CREATE TABLE t (note TEXT DEFAULT 'a;b', "Mixed" INT);
                CREATE INDEX t_note ON t (note);
                INSERT INTO t (note) VALUES ('x; y');
                """.trimIndent(),
            )

        // then
        assertThat(tables.keys).containsExactly("t")
        assertThat(tables.getValue("t").columns.keys).containsExactly("note", "mixed")
    }

    @Test
    fun `reads temporary tables and leaves out statements that define no columns`() {
        // when
        val tables =
            tablesOf(
                """
                CREATE GLOBAL TEMPORARY TABLE scratch (id INT);
                CREATE TABLE;
                CREATE TABLE nameless_body;
                CREATE TABLE copy AS SELECT * FROM scratch;
                CREATE TABLE IF NOT EXISTS fresh (id INT);
                CREATE TABLE odd (lonely, id INT, UNIQUE (id), PRIMARY KEY, PRIMARY KEY nope, PRIMARY KEY (nope));
                """.trimIndent(),
            )
        val oddId = tables.getValue("odd").columns.getValue("id")

        // then
        assertThat(tables.keys).containsExactly("scratch", "fresh", "odd")
        assertThat(tables.getValue("odd").columns.keys).containsExactly("id")
        assertThat(oddId.primaryKey).isFalse()
    }

    @Test
    fun `a comma in an array or a subscript separates no columns`() {
        // when
        val columns =
            columns(
                """
                CREATE TABLE t (
                    tags text[] DEFAULT ARRAY['a'::text, 'b'::text] NOT NULL,
                    grid INT [3][3] DEFAULT ARRAY[ARRAY[1, 2], ARRAY[length('(x'), 4]],
                    id UUID PRIMARY KEY
                );
                ALTER TABLE t ADD COLUMN more text[] NOT NULL DEFAULT ARRAY['c', 'd'], ADD n INT;
                """.trimIndent(),
            )

        // then
        assertThat(columns.keys).containsExactly("tags", "grid", "id", "more", "n")
        assertThat(columns.getValue("tags")).isEqualTo(SqlColumn("tags", "text[]", notNull = true, hasDefault = true))
        assertThat(columns.getValue("grid").type).isEqualTo("int[3][3]")
        assertThat(columns.getValue("more")).matches { it.notNull && it.hasDefault }
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '`',
        value = [
            "CREATE TABLE t (id INT, 'b'::text NOT NULL) | ''b'::text' is not the name of a column",
            "CREATE TABLE t (id INT, 5)                  | '5' is not the name of a column",
            "CREATE TABLE t (id NOT NULL)                | The column 'id' has no type",
        ],
    )
    fun `a definition that is no column is refused, not read as one`(
        sql: String,
        message: String,
    ) {
        // expect
        assertThatThrownBy { tablesOf(sql) }.isInstanceOf(SqlUnreadable::class.java).hasMessage(message)
    }

    @Test
    fun `the action of a foreign key gives a column no default`() {
        // when
        val columns =
            columns(
                """
                CREATE TABLE t (
                    a UUID REFERENCES x (id) ON DELETE SET DEFAULT ON UPDATE SET NULL,
                    b UUID DEFAULT gen_random_uuid() REFERENCES x (id) ON DELETE SET DEFAULT
                );
                """.trimIndent(),
            )

        // then
        assertThat(columns.getValue("a").hasDefault).isFalse()
        assertThat(columns.getValue("b").hasDefault).isTrue()
    }

    @Test
    fun `exclude is the name of a column, unless an exclusion constraint follows it`() {
        // when
        val columns =
            columns(
                """
                CREATE TABLE t (
                    exclude BOOLEAN,
                    room INT,
                    EXCLUDE USING gist (room WITH =),
                    EXCLUDE (room WITH =)
                );
                """.trimIndent(),
            )

        // then
        assertThat(columns.keys).containsExactly("exclude", "room")
    }

    @Test
    fun `a new primary key takes the place of the one before`() {
        // when
        val tables =
            tablesOf(
                """
                CREATE TABLE t (id UUID PRIMARY KEY, code TEXT);
                ALTER TABLE t DROP CONSTRAINT t_pkey;
                ALTER TABLE t ADD PRIMARY KEY (code);
                CREATE TABLE u (id UUID PRIMARY KEY);
                ALTER TABLE u DROP CONSTRAINT u_pkey, ADD COLUMN key INT PRIMARY KEY;
                """.trimIndent(),
            )

        // then
        val keys =
            tables.mapValues { (_, table) ->
                table.columns.values
                    .filter { it.primaryKey }
                    .map { it.name }
            }

        assertThat(keys).isEqualTo(mapOf("t" to listOf("code"), "u" to listOf("key")))
        // PostgreSQL keeps the not null of a column whose primary key is dropped.
        assertThat(
            tables
                .getValue("t")
                .columns
                .getValue("id")
                .notNull,
        ).isTrue()
    }

    @Test
    fun `skips alter table actions it cannot apply`() {
        // given
        val sql =
            """
            CREATE TABLE t (id INT, a INT, b INT GENERATED BY DEFAULT AS IDENTITY, c INT);
            ALTER TABLE;
            ALTER TABLE t RENAME TO;
            ALTER TABLE ghost RENAME TO spirit;
            ALTER TABLE ghost ADD COLUMN x INT;
            ALTER TABLE t ADD;
            ALTER TABLE t ADD COLUMN lonely;
            ALTER TABLE t ADD COLUMN IF NOT EXISTS d INT;
            ALTER TABLE t ADD CONSTRAINT t_check CHECK (a > 0);
            ALTER TABLE t DROP CONSTRAINT t_check;
            ALTER TABLE t DROP COLUMN;
            ALTER TABLE t DROP;
            ALTER TABLE t RENAME CONSTRAINT x TO y;
            ALTER TABLE t RENAME COLUMN;
            ALTER TABLE t RENAME COLUMN a b;
            ALTER TABLE t RENAME COLUMN a TO;
            ALTER TABLE t RENAME COLUMN nope TO other;
            ALTER TABLE t OWNER TO admin;
            ALTER TABLE t ALTER COLUMN;
            ALTER TABLE t ALTER COLUMN nope SET NOT NULL;
            ALTER TABLE t ALTER COLUMN a SET STATISTICS 100;
            ALTER TABLE t ALTER COLUMN b DROP IDENTITY;
            ALTER TABLE t ALTER COLUMN c ADD GENERATED ALWAYS AS IDENTITY;
            ALTER TABLE t ALTER COLUMN a TYPE text COLLATE "C";
            """.trimIndent()

        // when
        val tables = tablesOf(sql)
        val columns = tables.getValue("t").columns

        // then
        assertThat(tables.keys).containsExactly("t")
        assertThat(columns.keys).containsExactly("id", "a", "b", "c", "d")
        assertThat(columns.getValue("a").type).isEqualTo("text")
        assertThat(columns.getValue("b")).matches { !it.hasDefault }

        assertThat(columns.getValue("c")).matches { it.notNull && it.hasDefault }
    }

    @Test
    fun `reads doubled quotes, dollars that open no body, and a comment at the end`() {
        // when
        val tables =
            tablesOf(
                "CREATE TABLE t (note TEXT DEFAULT 'it''s; fine', p INT DEFAULT $1, " +
                    $$"q TEXT DEFAULT $x, a$b$c INT);\n" +
                    $$"CREATE TABLE u (id INT, r$b$s INT); DROP TABLE a,,b; -- a comment at the end",
            )

        // then
        assertThat(columnsByTable(tables))
            .isEqualTo(mapOf("t" to listOf("note", "p", "q", $$"a$b$c"), "u" to listOf("id", $$"r$b$s")))
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(
        strings = [
            """INSERT INTO a VALUES (E'customer\'s; (');""",
            """INSERT INTO a VALUES (e'a \\', E'it''s \'');""",
            """INSERT INTO a VALUES (DATE'2026-01-01', 'C:\');""",
            $$"CREATE FUNCTION f() RETURNS void AS $body1$ DROP TABLE t; it's ( $body1$ LANGUAGE sql;",
            $$"CREATE FUNCTION f() RETURNS void AS $é_2$ DROP TABLE t; $$ $é_2$ LANGUAGE sql;",
            "/* a /* nested; */ comment's ( */",
            "CREATE RULE r AS ON INSERT TO a DO ALSO (DELETE FROM b; DELETE FROM c);",
            "COPY a (id, note) FROM stdin;\n1\tcustomer's (\n2\t/*\n\\.\n",
            "COPY a FROM STDIN WITH (FORMAT csv);\r\n1,\"it's\r\n\\.\r\n",
            "\\set ON_ERROR_STOP on",
            "\\echo 'it''s; (\r\n\\connect shop",
        ],
    )
    fun `the statement after one that PostgreSQL reads as a whole is read`(sql: String) {
        // when
        val tables = tablesOf("CREATE TABLE t (id INT);\n$sql\nCREATE TABLE u (id INT);")

        // then
        assertThat(tables.keys).containsExactly("t", "u")
    }

    @Test
    fun `a parenthesis or bracket that closes nothing is read past`() {
        // when
        val tables = tablesOf("CREATE TABLE t (id INT);\nSELECT 1);\nSELECT 2];\nCREATE TABLE u (id INT);")

        // then
        assertThat(tables.keys).containsExactly("t", "u")
    }

    @Test
    fun `a command of psql may be the last line, without a line break`() {
        // when
        val tables = tablesOf("CREATE TABLE t (id INT);\n\\q")

        // then
        assertThat(tables.keys).containsExactly("t")
    }

    @Test
    fun `data that COPY reads may run to the end of the script`() {
        // when
        val tables = tablesOf("CREATE TABLE t (id INT);\nCOPY t FROM stdin;\n1\tit's (")

        // then
        assertThat(tables.keys).containsExactly("t")
    }

    @ParameterizedTest(name = "[{0}]")
    @CsvSource(
        delimiter = '|',
        quoteCharacter = '`',
        value = [
            "CREATE TABLE t (                        | The parenthesis that opens at line 2 does not end",
            "CREATE TABLE t (id INT                  | The parenthesis that opens at line 2 does not end",
            "ALTER TABLE t ADD PRIMARY KEY (         | The parenthesis that opens at line 2 does not end",
            "CREATE TABLE t (a NUMERIC(3, b INT);    | The parenthesis that opens at line 2 does not end",
            "CREATE TABLE t (a INT DEFAULT ARRAY[1); | The bracket that opens at line 2 does not end",
            "SELECT ARRAY[1, 2                       | The bracket that opens at line 2 does not end",
            "SELECT 'never closed; at all            | The text that opens at line 2 does not end",
            "SELECT E'never closed\\'                 | The text that opens at line 2 does not end",
            "SELECT E'never closed\\                  | The text that opens at line 2 does not end",
            "ALTER TABLE \"t ADD a INT;               | The quoted name that opens at line 2 does not end",
            $$"DO $body$ never closed; $$              | The body that opens at line 2 does not end",
            "/* never /* closed */                   | The comment that opens at line 2 does not end",
        ],
    )
    fun `a script with a part that does not end is refused, with the line it opens at`(
        sql: String,
        message: String,
    ) {
        // expect
        assertThatThrownBy { tablesOf("CREATE TABLE t (id INT);\n$sql\n") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage(message)
    }

    @Test
    fun `a quoted name may hold a dot, a quote, a comma or a parenthesis`() {
        // when
        val tables =
            tablesOf(
                """
                CREATE TABLE "my.schema"."my.table" ("a.b" INT, "a ""b"" c" INT, "c, (d" INT, PRIMARY KEY ("a.b"));
                CREATE TABLE "Old.Name" (id INT);
                ALTER TABLE public."Old.Name" RENAME TO "new.name";
                ALTER TABLE "new.name" RENAME COLUMN id TO "x.y";
                """.trimIndent(),
            )
        val key = tables.getValue("my.table").columns.values

        // then
        assertThat(columnsByTable(tables))
            .isEqualTo(mapOf("my.table" to listOf("a.b", "a \"b\" c", "c, (d"), "new.name" to listOf("x.y")))
        assertThat(key.single { it.primaryKey }.name).isEqualTo("a.b")
    }

    @Test
    fun `tables of one name in two schemas are kept apart, and neither can be named`() {
        // when
        val schema =
            SqlSchema.read(
                """
                CREATE TABLE app.orders (id INT, note TEXT);
                CREATE TABLE audit.orders (id INT, at TIMESTAMP);
                ALTER TABLE audit.orders ADD COLUMN who TEXT;
                CREATE TABLE lines (id INT);
                """.trimIndent(),
            )

        // then
        assertThat(schema.tables.keys).containsExactly("lines")
        assertThat(schema.ambiguous).isEqualTo(mapOf("orders" to listOf("app.orders", "audit.orders")))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "CREATE TABLE audit.orders (id INT, at TIMESTAMP); DROP TABLE audit.orders;",
            "CREATE TABLE audit.orders (id INT, at TIMESTAMP); DROP TABLE IF EXISTS audit.orders;",
            "DROP TABLE IF EXISTS audit.orders;",
            "ALTER TABLE audit.orders DROP COLUMN note;",
            "ALTER TABLE IF EXISTS audit.orders DROP COLUMN note;",
            "CREATE TABLE audit.orders (id INT); ALTER TABLE audit.orders RENAME TO old_orders; DROP TABLE old_orders;",
            "CREATE TABLE audit.orders (id INT); ALTER TABLE orders DROP COLUMN note; DROP TABLE audit.orders;",
        ],
    )
    fun `a statement on a table changes no table of that name in another schema`(statements: String) {
        // expect
        assertThat(columnsByTable(tablesOf("CREATE TABLE app.orders (id INT, note TEXT);\n$statements")))
            .isEqualTo(mapOf("orders" to listOf("id", "note")))
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "CREATE TABLE orders (id INT)        | ALTER TABLE public.orders ADD note TEXT",
            "CREATE TABLE public.orders (id INT) | ALTER TABLE orders ADD note TEXT",
            "CREATE TABLE public.orders (id INT) | ALTER TABLE IF EXISTS orders ADD note TEXT",
            "CREATE TABLE app.orders (id INT)    | ALTER TABLE orders ADD note TEXT",
            "CREATE TABLE orders (id INT)        | ALTER TABLE app.orders ADD note TEXT",
            "CREATE TABLE main.app.orders (a INT) | CREATE TABLE app.orders (id INT, note TEXT)",
            "CREATE TABLE public.orders (id INT, note TEXT) | CREATE TABLE IF NOT EXISTS orders (id INT)",
            "CREATE TABLE app.orders (id INT, note TEXT)    | ALTER TABLE app.orders SET SCHEMA audit",
        ],
    )
    fun `a name with or without a schema finds the only table it can mean`(
        create: String,
        statement: String,
    ) {
        // expect
        assertThat(columnsByTable(tablesOf("$create;\n$statement;"))).isEqualTo(mapOf("orders" to listOf("id", "note")))
    }

    @Test
    fun `a table that moves to another schema can be named again`() {
        // given
        val sql =
            """
            CREATE TABLE orders (id INT);
            CREATE TABLE audit.orders (id INT);
            ALTER TABLE audit.orders SET SCHEMA archive;
            ALTER TABLE archive.orders RENAME TO old_orders;
            ALTER TABLE old_orders SET SCHEMA;
            ALTER TABLE old_orders RENAME TO;
            """.trimIndent()

        // expect
        assertThat(tablesOf(sql).keys).containsExactlyInAnyOrder("orders", "old_orders")
    }

    @Test
    fun `a generated column is not null only when it is an identity`() {
        // when
        val columns =
            columns(
                """
                CREATE TABLE t (
                    a INT GENERATED ALWAYS AS IDENTITY,
                    b INT GENERATED BY DEFAULT AS IDENTITY (START WITH 10),
                    c TEXT GENERATED ALWAYS AS (upper(d)) STORED REFERENCES identity(id),
                    d TEXT
                );
                """.trimIndent(),
            )

        // then
        assertThat(columns.filterValues { it.notNull }.keys).containsExactly("a", "b")
        assertThat(columns.filterValues { it.hasDefault }.keys).containsExactly("a", "b", "c")
    }

    @Test
    fun `a column accepts null unless it is not null or part of the primary key`() {
        // expect
        assertThat(SqlColumn("a", "int").acceptsNull).isTrue()
        assertThat(SqlColumn("a", "int", notNull = true).acceptsNull).isFalse()
        assertThat(SqlColumn("a", "int", primaryKey = true).acceptsNull).isFalse()
    }

    private fun columns(
        sql: String,
        table: String = "t",
    ) = tablesOf(sql).getValue(table).columns

    private fun tablesOf(sql: String): Map<String, SqlTable> = SqlSchema.read(sql).tables

    private fun columnsByTable(tables: Map<String, SqlTable>): Map<String, List<String>> =
        tables.mapValues { (_, table) -> table.columns.map { it.key } }
}
