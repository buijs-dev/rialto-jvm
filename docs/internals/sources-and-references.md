# Sources and references: internals

How rialto-jvm loads the sources of a contract and resolves `<source>#<location>` references into them. What a tool
must do, and why, is in the guide
[Sources and references](https://github.com/buijs-dev/rialto-spec/blob/develop/docs/guides/sources-and-references.md)
and in [Sources and references](https://github.com/buijs-dev/rialto-spec/blob/develop/spec/contract.md#sources-and-references)
of the specification; this document is about the code. Remote sources have their own document,
[Remote sources: internals](remote-sources.md). All classes are in `rialto-core`, package
`dev.buijs.rialto.core.sources.api`, unless the table says otherwise.

## Overview

| Class | Role |
|---|---|
| `Sources` | The sources of one contract: `load` reads them, `resolve` resolves a reference, `table` and `element` give what a reference points at |
| `Sources.Resolution` | The result of `resolve`: `Resolved`, `UnknownSource`, `Unloaded` or `Missing(source)` |
| `SourceContent` | A source that could be read: `Document` (OpenAPI, AsyncAPI or JSON Schema, a `LocatedDocument`) or `Sql` (tables by lower-case name) |
| `SourcePath` | What the `path` of a source is: a remote URL, a glob over migrations, or a file |
| `SourceRef` | A reference taken apart: `source` before `#`, `location` after it; for SQL `table` and `column`, in lower case |
| `OpenApiOperation` | A REST binding taken apart: the `source`, the `path` template and the `method` of `<source>#/paths/<path>/<method>` |
| `SourceLoader` | Loads one source at a time and reports `RIALTO-S001`; private to `Sources.kt` |
| `sqlMigrations(base, path)` | The files a migrations path matches, in version order |
| `SqlSchema` (`core.sources.sql`), `SqlTable`, `SqlColumn` | A reader of DDL, and the tables and columns it gives |
| `SqlTables`, `SqlName` (`core.sources.sql`) | The tables that the statements have made so far, by SQL schema and name |
| `SqlLexer`, `SqlDialect` (`core.sources.sql`) | Cut SQL into statements and tokens; and the settings in which dialects differ, for PostgreSQL only so far |
| `SchemaDialect` | The dialect of the schemas in a source: draft-07, 2019-09 or 2020-12, and whether the keywords next to a `$ref` count (K1.14, M2.8) |
| `SchemaRefs` (`core.sources`) | The `$ref` a tool follows, a JSON Pointer within the same document, and what it rejects in the parts a reference reaches (K1.12) |
| `LocatedDocument` (`core.document.api`) | Reads an OpenAPI, AsyncAPI or JSON Schema document as a tree with the position of every element |
| `YamlAliases` (`core.document`) | The aliases of a YAML source, each read as the node of its anchor |
| `Glob` (`core.utilities`) | The path patterns of `include` and of migrations |
| `FormatChecks` (`core.profiles.format`) | Checks every reference of the contract, section by section |
| `Reference`, `ReferenceCollector`, `ReferenceSourceUse` (`core.profiles.format`) | A reference and where it stands, with the kinds of source its key accepts; the `*References()` functions build them per section |
| `FormatReferenceChecks` (`core.profiles.format`) | Resolves each `Reference`: a name against the declared elements of its `ReferenceKind`, an external one against the sources, with the kind of its source (K1.13) and the `$ref` it reaches (K1.12) |
| `FormatDialectChecks` (`core.profiles.format`) | A `jsonschema` source whose `$schema` names a dialect the tool does not read (K1.14) |

A run goes through the steps of `ContractValidator.validate`; sources are step 5:

```text
ContractValidator.validate
  ├─ 1–4. read, version, JSON Schema, model    any error stops here
  ├─ 5. Sources.open(contract, document, remote)
  │    └─ per entry under sources, in order: SourceLoader.load(name, source)
  │         ├─ sql and '*' in path          → loadMigrations: migrations(...), SqlSchema.read
  │         │    └─ no file                 → S001 "matches no migration"
  │         ├─ "://" in path                → RemoteSession.resolve (S003, S004, S005)
  │         ├─ otherwise                    → the path relative to the contract
  │         ├─ file does not exist          → S001 "not found"
  │         ├─ sql                          → SqlSchema.read(file)
  │         ├─ openapi, asyncapi, jsonschema → LocatedDocument.read(file)
  │         └─ exception while reading      → S001 "cannot be read"
  │    └─ session.checkLock()               an unreadable lock (K010), see remote sources
  └─ 6. FormatChecks: FormatReferenceChecks.check(Reference.External) for every reference
       └─ sources.resolve(reference, declared)
            ├─ UnknownSource                → K004 "Unknown source …"
            ├─ Missing                      → S002 "'<location>' does not exist in <file>"
            ├─ Ambiguous                    → S002 "'<location>' is in more than one SQL schema of <file>"
            ├─ Resolved                     → the kind of the source (S007), then the `$ref` it reaches (S006, S002)
            └─ Unloaded                     → nothing
  └─ 8. opened.finish(failed)               the lock, after every check, see remote sources
```

Loading never fails as a whole. A source that cannot be read is missing from `Sources.loaded` and is a finding in
`Sources.diagnostics`; the other sources are still loaded and step 6 still runs, so one run shows every mistake. A
reference into a source that did not load resolves to `Unloaded`, which is not reported again.

## Loading a source

- **The path.** `RemoteSources.isRemote` takes a path with `://` as remote. A local path is resolved against the
  directory of the contract file (`toAbsolutePath().parent`) and normalized. For a contract over several files that
  is the root: `Sources.open` gets the bundled document, and only the root has `sources`.
- **The location of `RIALTO-S001`** is `/sources/<name>/path` in the contract, with the name escaped as a JSON
  Pointer segment.
- **A document source** is read by `LocatedDocument.read`: as JSON when the file name ends in `.json`, otherwise as
  YAML. A remote source is read from its cached copy, which keeps the file name of the URL (`sha256/<hash>/<name>`),
  so the same rule applies, and its text is also read as JSON when it starts with `{`, as many a URL does not say that
  it serves JSON; text that then is no JSON is read as YAML. The text must be one document and a mapping, without a key used twice; anything else
  throws and is `S001` "cannot be read" with the message of the exception. An empty file is an empty mapping. YAML is
  read up to 64 MiB (`ContractMapper.yamlSettings`).
- **An alias** in a YAML source is the node of the last anchor of its name before it, and is located at the alias.
  `<<` is an ordinary key, as YAML 1.2 has no merge keys. An alias without an anchor, one in the node it stands for,
  and aliases that together repeat more than 1,000,000 elements are `S001`: a few lines of aliases can stand for more
  elements than fit in memory. Jackson does not give the anchor of a scalar, so `YamlAliases` reads the anchors from
  the events of snakeyaml-engine, and only when the text has an `&`.
- **A `jsonschema` source** is a document source. `SchemaDialect.of(kind, root)` gives the dialect of its schemas
  from `$schema` at the root, 2020-12 without one; OpenAPI 3.0 and AsyncAPI are read as draft-07, later OpenAPI as
  2020-12. A `$schema` the tool does not read is `RIALTO-S008` at the `path` of the source (`FormatDialectChecks`), with
  the value as it is written.
- **An SQL source** is read by `SqlSchema.read`. The reader skips a statement it does not understand, so an SQL file is
  `S001` only when it does not exist, cannot be read, or has a part that does not end (see
  [The SQL reader](#the-sql-reader)).
- **`dialect`** is read into the model (`Source.dialect`); the loader and `SqlSchema` do not use it: all SQL is read as
  that of PostgreSQL.

## Resolving a reference

`SourceRef.of(reference)` splits on the first `#`. `Sources.resolve(reference, declared)` then:

1. returns `UnknownSource` when the name is not in `declared`, the keys of `sources` of the contract;
2. returns `Unloaded` when the source is declared but not in `loaded`;
3. looks up the location: for a `Document`, `LocatedDocument.at(location)`; for an `Sql` source, the table and, when
   the location has a `.`, the column;
4. returns `Resolved`, or `Missing(source)` with the loaded source, so the message can name its file.

- **JSON Pointer.** `LocatedDocument.at` returns null for a location that is not empty and does not start with `/`,
  so `api#components/schemas/X` is `Missing`. Otherwise it uses Jackson's `JsonNode.at`, which decodes `~1` and `~0`
  (RFC 6901); a missing node is null.
- **SQL.** `SourceRef.table` is the part before the first `.`, `column` the part after it, both in lower case. The
  tables and columns of `SqlSchema` are keyed in lower case too, so `db#THING` resolves against `CREATE TABLE Thing`.
- **The message of `S002`** names `source.file.fileName`. For migrations, `SourceContent.Sql.file` is the directory of
  the first file in version order, so the message names that directory.

A `Reference.External` is made for every place where the contract holds a reference: the `rest`
operations of an operation, the `channel` of an event and of a stream, the `deadLetter` of a subscription, the
`source` and `target` of a mapping when they contain `#`, the `scheme` of `auth.scopes` and `auth.apiKeys`, and in
`storage` the `table` and every column the entry names (`columns`, joins and their keys, `children`, `links`,
`version`, `delete`, `storageKey`, `blobs`) and the `table` of each variant of its `union`. A column is checked as `<table>.<column>`, with `<table>` the reference
of the table it belongs to: the `ownerKey` of a child to that of the owner, its `parentKey` and `order` to that of the
child, which is the table of the type of one element of the property (the value of a `map`). A `rest` operation is a `Reference.External` with `operation = true`: besides resolving,
its location must be `/paths/<path>/<method>` with an HTTP method of OpenAPI (`OpenApiOperation.of`), else it is `S002`,
because a path item or an element inside an operation is no operation to bind to. `Contract.sourceReferences()` makes the `successor` of a source a `Reference.Name` of `ReferenceKind.SOURCE` (`K004`).

`Sources.table(reference)` and `Sources.element(reference)` give the `SqlTable` or the `JsonNode` a reference points
at, or null. They, `SourceRef` and `OpenApiOperation` are public, so a generator that reads a `ValidContract` looks a
reference up the way validation resolved it, without parsing it again.

## Migrations

`SourceLoader` treats an `sql` source with `*` in its `path` as migrations; `**` contains `*`, so it counts too.

- **Matching.** `Glob.files(base, path)` starts from the directory before the first segment with `*`, which may be a
  symbolic link and may lie outside `base`, and follows the rest segment by segment: `*` is any text within a segment,
  `**` any number of segments, a final `**` every file below its directory. When the directory does not exist, nothing
  matches. The same patterns serve `include`, see
  [contracts over several files](contracts-over-several-files.md#include-paths).
- **Order.** `sqlMigrations` sorts the matches with one comparator. `versionOf` reads the version with
  `^V(\d+(?:[._]\d+)*)__` on the file name: `.` and `_` separate parts, and each part is a `BigInteger`, so a
  timestamp such as `V20261120120000` is a version. Two versions compare part by part; when one is a prefix of the
  other, the shorter comes first. A file with a version comes before one without. Files without a version compare by
  their path, written with `/`, in `codePointOrder`, the code point order of the specification, and so do files of one
  version, such as `V1__` and `V01__`. That path is relative to the directory the search starts from
  (`Glob.directory`), not to the contract, so a bundle written elsewhere reads the files in the same order (K5.1). The directory of a file plays no part in the version, so `db/nested/V3__x.sql` comes between
  `db/V2__` and `db/V10__`.
- **One schema.** `SqlSchema.read(files)` applies the files in that order to one map of tables. Each file is cut into
  statements on its own, without a byte order mark, so a comment or statement never runs on into the next file.
- **Build inputs.** `ContractFiles.inputs` uses the same `sqlMigrations` function, so the Gradle plugin tracks every
  matched file as an input of its tasks.

## The SQL reader

`SqlSchema.read(files)` applies the statements in order to an `SqlTables`, and gives the tables by name and the names that
are ambiguous. It is a reader of DDL, not a full SQL parser.

**Statements.** `SqlLexer.statements` splits the text on `;` outside parentheses and outside the spans of
`SqlDialect.POSTGRESQL`, each read as a whole: texts (`'…'`, and `E'…'` with `\` as escape), double-quoted names, bodies
between `$$` or `$tag$`, `--` comments, and `/* */` comments, which nest. A doubled quote is an escaped quote. The
comments are left out, and so is the data after `COPY … FROM stdin;`, up to the line `\.`. A command of psql, such as
`\set ON_ERROR_STOP on`, is left out up to the end of its line.

**Not read.** The columns that a table takes from another one with `INHERITS (…)` or `PARTITION OF` are missing.

A parenthesis or span that does not end makes the script unreadable, "The text that opens at line 3 does not end": what
follows could be in it or after it, and a guess would lose tables without a word.

A `SqlDialect` holds what differs between dialects as data: the quote around names, the spans, and the statement that
reads data. Another dialect is another value of it, not another reader.

**Names.** A name is read without double quotes and in lower case, split on each `.` outside quotes: `public."T"` is `t`
in the schema `public`, and `public."a.b"` is `a.b`. A reference splits a table and a
column on the first `.`, so a contract cannot refer to a table with a `.` in its name, but it can to such a column.

**SQL schemas.** `SqlTables` keeps each table by its schema and name. A name without a schema means `public`. When that has
no such table, it means the only table of that name in any schema, as the script does not show every setting that decides
the schema (`search_path`). For the same reason, a name with a schema also finds a table that was made without one. A
statement with `IF EXISTS` only finds a table in its own schema, because it may mean one that is not there. In a contract
a table has no schema, so a name in two schemas is `Ambiguous`, but only for a reference that uses it.

**What a statement does:**

| Statement | Effect |
|---|---|
| `CREATE [GLOBAL \| LOCAL] [TEMP \| TEMPORARY \| UNLOGGED] TABLE name (…)` | Adds the table with its columns; replaces a table of that name |
| `CREATE TABLE IF NOT EXISTS name (…)` | As above, but leaves an existing table as it is |
| `ALTER TABLE [IF EXISTS] [ONLY] name RENAME TO other` | Renames the table |
| `ALTER TABLE [IF EXISTS] [ONLY] name SET SCHEMA other` | Moves the table to that schema |
| `ALTER TABLE [IF EXISTS] [ONLY] name action, action, …` | Applies each action below, in order; nothing when the table is unknown |
| `DROP TABLE [IF EXISTS] a, b [CASCADE]` | Removes each named table |
| Any other statement | Skipped, such as `CREATE INDEX`, `CREATE FUNCTION`, `CREATE EXTENSION`, `INSERT` and `CREATE TABLE … AS SELECT` |

**In the body of `CREATE TABLE`**, each definition separated by a top-level comma is a table constraint when it
starts with `PRIMARY`, `FOREIGN`, `UNIQUE`, `CHECK`, `CONSTRAINT`, `EXCLUDE` or `LIKE`. Of those, only
`[CONSTRAINT name] PRIMARY KEY (a, b)` has an effect: it marks the named columns as primary key and not null, also
when it stands before them. Any other definition with a name and a type is a column; one with only a name is
skipped.

**Actions of `ALTER TABLE`:**

| Action | Effect |
|---|---|
| `ADD [COLUMN] [IF NOT EXISTS] column` | Adds the column; replaces one of that name, except with `IF NOT EXISTS` |
| `ADD [CONSTRAINT name] PRIMARY KEY (…)` | Marks the columns as primary key and not null |
| `ADD` another table constraint | Nothing |
| `DROP [COLUMN] [IF EXISTS] name` | Removes the column |
| `DROP CONSTRAINT …` | Nothing |
| `RENAME [COLUMN] a TO b` | Renames the column |
| `RENAME CONSTRAINT …` | Nothing |
| `ALTER [COLUMN] name SET NOT NULL` / `DROP NOT NULL` | Sets or clears not null |
| `ALTER [COLUMN] name SET DEFAULT …` / `DROP DEFAULT` | Sets or clears `hasDefault` |
| `ALTER [COLUMN] name DROP IDENTITY` | Clears `hasDefault` |
| `ALTER [COLUMN] name ADD GENERATED …` | Sets not null and `hasDefault` |
| `ALTER [COLUMN] name SET DATA TYPE t` / `TYPE t [USING …]` | Changes the type |
| Any other action, such as `OWNER TO` or `SET STATISTICS`, or one on an unknown column | Nothing |

**What a column records** (`SqlColumn`):

| Field | Value |
|---|---|
| `name` | The name, in lower case |
| `type` | The words up to the first column constraint (`NOT`, `NULL`, `PRIMARY`, `DEFAULT`, `REFERENCES`, `CHECK`, `UNIQUE`, `CONSTRAINT`, `GENERATED`, `COLLATE`) or `USING`, in lower case, without parenthesized groups: `VARCHAR(40)` is `varchar`, `timestamp(3) with time zone` is `timestamp with time zone`, `VARCHAR(50)[]` is `varchar[]` |
| `notNull` | `NOT NULL`, `PRIMARY KEY`, `GENERATED … IDENTITY`, or a serial type (`serial`, `bigserial`, `smallserial`, `serial2`, `serial4`, `serial8`) |
| `primaryKey` | `PRIMARY KEY` on the column, or a primary key table constraint that names it |
| `hasDefault` | `DEFAULT`, any `GENERATED` (identity or expression), or a serial type |

`acceptsNull` is true when the column is neither `notNull` nor part of the primary key. A column `GENERATED ALWAYS
AS (expression) STORED` has a default but accepts null. `NULL`, `REFERENCES`, `CHECK`, `UNIQUE` and `COLLATE` on a
column are skipped.

## Failure handling

| Failure | Result |
|---|---|
| A local source file does not exist | `S001` "Source '<name>' not found: <path>" at `/sources/<name>/path`; the source is not loaded |
| A document source is not valid YAML or JSON, not a mapping, has two documents or a duplicate key, or has an alias or number that stands for no value | `S001` "Source '<name>' cannot be read: <message>" |
| Any other exception while reading a file | `S001` "cannot be read", with the message of the exception |
| SQL with a parenthesis, text, quoted name, body or comment that does not end | `S001` "Source '<name>' cannot be read: <file>: The <part> that opens at line <n> does not end" |
| SQL with a definition in a table that has no name or no type | `S001` "Source '<name>' cannot be read: <file>: The column '<column>' has no type", or "'<text>' is not the name of a column" |
| A migrations path matches no file | `S001` "Source '<name>' matches no migration: <path>" |
| A remote source fails | The codes of `RemoteSession`; see [Remote sources: internals](remote-sources.md) |
| A reference names an undeclared source | `K004` "Unknown source '<source>' in '<reference>'" at the pointer of the reference |
| A reference into a loaded source does not resolve | `S002` "'<location>' does not exist in <file>" at the pointer of the reference |
| A reference to a table that is in more than one SQL schema | `S002` "'<location>' is in more than one SQL schema of <file>", with the tables in the hint |
| A `rest` per source with a reference into another source than its key | `K004` "'<reference>' points into '<source>', but its key is '<key>'" at the key |
| A reference into a source that did not load | Nothing: the `S001` of the source is the finding |
| An SQL statement or action the reader does not understand | Skipped, without a finding |

## Tests

| Test class | What it covers |
|---|---|
| `SourcesTest` | `S001` for a missing or broken source and for migrations that match nothing, `S002` by JSON Pointer and by table and column in any case, `K004` for an undeclared source and a `successor`, no second finding for a source that did not load, the version order of migrations (subdirectories, timestamps, files without a version, equal versions), each migration read on its own, SQL that does not end, `SourceRef` |
| `SqlSchemaTest` | Type names, `NOT NULL`, primary keys (also as a constraint before the columns), defaults, identity, generated and serial columns, every `ALTER TABLE` action and the ones that are skipped, `DROP TABLE`, temporary tables, statements without columns, comments, strings, dollar-quoted bodies and `COPY` data, each part that does not end, quoted names with a dot or quote, `acceptsNull` |
| `format.*ReferencesTest` | Each place a reference can stand, set to an element that does not exist, gives `S002` or `K004` at its pointer, against the Shipment example in the test resources (`openapi.json`, `asyncapi.json`, `schema.sql`) |
| `LocatedDocumentTest`, `LoadingTest` | Reading JSON and YAML, positions, one document, a mapping, duplicate keys, an empty document, aliases and their limit, documents over 3 MiB |
| `JsonPointerTest` | Escaping segments |
| `ContractFilesTest` | `Glob`, and the migrations of a source as inputs of a build (`ContractFiles.inputs`) |
| `RialtoPluginTest` | The Gradle plugin tracks local sources and each migration as inputs |
| `ContractValidatorTest` | The test contracts of the specification, including `invalid/missing-source.yaml` (`S001`) and `invalid/unresolved-external.yaml` (`S002`) |
