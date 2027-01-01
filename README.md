# Rialto JVM
[![](https://img.shields.io/badge/Buijs-Software-blue)](https://buijs.dev/)
[![GitHub](https://img.shields.io/github/license/buijs-dev/rialto-jvm?color=black)](https://github.com/buijs-dev/rialto-jvm/blob/main/LICENSE)
[![codecov](https://codecov.io/gh/buijs-dev/rialto-jvm/branch/develop/graph/badge.svg?token=zeRQJQ2dtD)](https://codecov.io/gh/buijs-dev/rialto-jvm)
[![CodeScene Average Code Health](https://codescene.io/projects/88437/status-badges/average-code-health)](https://codescene.io/projects/88437)
[![CodeScene System Mastery](https://codescene.io/projects/88437/status-badges/system-mastery)](https://codescene.io/projects/88437)

The JVM tooling for [Rialto](https://rialto.buijs.dev/): a library, a command line tool and a Gradle plugin
that read, check and bundle Rialto contracts.

A **Rialto contract** describes a service once: its domain types, its operations, its events, how it is stored and how
it is shown. It does not repeat what OpenAPI, AsyncAPI, SQL, etc. already say; it points into those documents. Generators
in any language read the same contract and produce code that agrees on identity, constraints, wire formats and columns.

This repository makes sure such a contract is **correct before anything is generated from it**. A contract that passes
`rialto validate` has a valid structure, and every name and every reference into its sources resolves. Each finding
comes with a code, a file, a line and a hint.

```shell
rialto validate shipments.rialto.yaml
#error[RIALTO-S002] shipments.rialto.yaml:25:30 #/storage/Shipment/columns/note: 'shipment.delivery_notes' does not exist in migration (K1.2)
```

## Contents

- [Quick start](#quick-start)
- [Commands](#commands)
- [Features](#features)
- [Documentation](#documentation)
- [Architecture](#architecture)
- [Public API](#public-api)
- [Development](#development)
- [Guide for contributors and AI agents](#guide-for-contributors-and-ai-agents)
- [Roadmap](#roadmap)

## Quick start
Use Gradle to install the rialto cli tool locally:
```shell
./gradlew :rialto-cli:installDist

alias rialto=$PWD/rialto-cli/build/install/rialto/bin/rialto
```

Then use it to run commands, for example validate a contract:
```shell
rialto validate ../rialto-spec/examples/contracts/valid/minimal.yaml
```

A small example contract that builds on an OpenAPI document and a set of SQL migrations:

```yaml
rialto: "1.0.0"
info: {name: shipments, version: 1.0.0}

sources:
  api: {kind: openapi, path: openapi.json, version: 1.0.0, status: current}
  db: {kind: sql, path: "db/migration/*.sql", dialect: postgresql}

types:
  Shipment:
    kind: entity
    identity: [id]
    properties:
      id: {type: uuid}
      note: {type: string, nullable: true}

operations:
  getShipment:
    rest: api#/paths/~1shipments~1{id}/get   # an operation in the OpenAPI document
    parameters: {id: id}
    output: Shipment

storage:
  Shipment:
    table: db#shipment                       # a table in the SQL schema
    columns: {id: public_id, note: delivery_note}
```

Or write the domain in Kotlin or Java and let the Gradle plugin export the contract from it; see
[Export from annotated code](#export-from-annotated-code).

## Commands

The command line; `rialto` without arguments prints the usage:

| Command | What it does |
|---|---|
| `rialto validate [--format json] [--offline] <contract>...` | Checks each contract ([Validation](#validation)) |
| `rialto bundle [--offline \| --no-validate] --output <file> <contract>` | Validates a contract and writes it, also one over several files, as one document ([Contracts over several files](#contracts-over-several-files)) |
| `rialto sources update <contract>` | Accepts new versions of remote sources ([Remote sources](#remote-sources)) |
| `rialto conformance --spec <dir> [--jobs <n>] [--verbose] -- <command>...` | Runs a tool against the test contracts of the specification ([Conformance](#conformance)) |

`rialto --help` prints the usage and `rialto --version` the version. An option a command does not know, one given
twice, or one without its value is wrong usage, and the first line names it; after `--` every argument is a contract, also one that starts with
`-`. A finding names its file relative to the directory of the root, such as `x/types.yaml:3:7`.

Exit codes: `0` on success, `1` when a contract has errors or a file cannot be written, `64` on wrong usage, `70`
when rialto itself fails, and `130` when it is interrupted.

The Gradle plugin `dev.buijs.rialto` ([Gradle plugin](#gradle-plugin)):

| Task | What it does |
|---|---|
| `rialtoExport` | Exports the contract from annotated Kotlin or Java code ([Export from annotated code](#export-from-annotated-code)) |
| `rialtoValidate` | Checks the contract and fails the build on errors; exports first when there are export sources |
| `rialtoBundle` | Checks the contract and writes `build/rialto/bundled.rialto.yaml`; exports first when there are export sources |
| `rialtoSourcesUpdate` | Accepts new versions of remote sources (of the base, when exporting) |

The export from annotated code is a Gradle task and a library function (`ContractExporter.export`); the command
line has no `export` command.

## Features

| Feature | What it is for | CLI | Gradle |
|---|---|---|---|
| Validation | Stop a broken contract before it reaches a generator | `rialto validate` | `rialtoValidate` |
| Contracts over several files | Split a large contract for its authors; tools still see one document | (every command) | (every task) |
| Bundling | Publish that one document | `rialto bundle` | `rialtoBundle` |
| Local sources | Check references into OpenAPI, AsyncAPI, JSON Schema and SQL, including migrations | (every command) | (every task) |
| Remote sources | Build on external API, pinned to the reviewed version | `rialto sources update` | `rialtoSourcesUpdate` |
| Export from annotated code | Write the domain in Kotlin or Java; the contract follows from it | | `rialtoExport` |
| Machine-readable findings | Editors and CI annotate the exact place of each finding | `validate --format json` | |
| Conformance | Prove that a tool, this one or your own, judges the test contracts of the specification as it must | `rialto conformance` | |

### Validation

`rialto validate <contract>...` checks each contract and exits with `0` when all are valid, `1` when one has errors,
`64` on wrong usage and `70` when rialto itself fails. It checks, in this order:

1. the format version (`rialto: "1.0.0"`);
2. the JSON Schema of the contract format;
3. the sources the contract refers to;
4. every reference: to types, shapes, operations, events and views, and into the sources (`api#/paths/…`,
   `db#table.column`), plus unique names and valid type expressions (`list<Shipment?>`, `decimal(8,3)`);
5. the rules of the domain and mapping profiles and, of the REST profile, those of the parameters and plain lists, when
   every reference and type expression is right. A source that cannot be loaded skips only the rules that read the
   sources, which are those of the mapping and REST profiles.

Each later profile adds its own rules to this list (see [Roadmap](#roadmap)).

For tools, `--format json` prints one JSON document instead of text:

```console
$ rialto validate --format json unknown-type.yaml
{
  "valid" : false,
  "contracts" : [ {
    "file" : "unknown-type.yaml",
    "valid" : false,
    "diagnostics" : [ {
      "severity" : "error", "code" : "RIALTO-K004", "requirement" : "K1.2",
      "file" : "unknown-type.yaml", "line" : 11, "column" : 15,
      "pointer" : "/types/Thing/properties/owner/type",
      "message" : "Unknown type 'Person'", "hint" : null
    } ]
  } ]
}
```

Every code (`K` for the format, `S` for sources, `P` for profile rules, `E` for the export from annotated code) is
listed with its requirement in [docs/diagnostics.md](docs/diagnostics.md). The `K`, `S` and `P` codes are those of the
specification, so CI and editors can match on them.

### Contracts over several files

A root lists its fragments under `include`, with `*` (within a folder) and `**` (across folders):

```yaml
rialto: "1.0.0"
info: {name: shipments, version: 1.0.0}
include: [parts/**/*.rialto.yaml]
```

Every command reads the merged, bundled form, and findings still point at the fragment and line they are in. A name
may be declared in only one file. `rialto bundle --output bundled.rialto.yaml contract.rialto.yaml` writes the merged
document and rewrites local source paths so that they still resolve from the new location. It validates the contract
first, as `rialto validate` does, and writes nothing when there are errors. `--offline` reads remote sources from the
cache only; `--no-validate` checks the structure only (the JSON Schema), and reads no sources.

Write a bundle where no `include` matches it. With `include: ["**/*.rialto.yaml"]` a bundle in `build/` below the root is a
fragment in the next run, which is `RIALTO-K008`. A pattern that names a directory, such as `parts/**`, prevents this.

A bundle with remote sources gets a lock of its own with the same pins, such as `bundled.rialto.lock`. Publish the two
together, so that a reader gets the same documents.

### Sources

| Kind | Referenced as | Example |
|---|---|---|
| `openapi`, `asyncapi` | JSON Pointer into the document | `api#/paths/~1shipments/get` |
| `jsonschema` | JSON Pointer into the document | `schema#/$defs/Shipment` |
| `sql` | table, or table and column (any case) | `db#shipment`, `db#shipment.public_id` |

A SQL source can be a single schema file or a glob over migrations (`db/migration/*.sql`). The migrations are applied
in version order (`V1__`, `V2__`, `V1.10__`). The schema is read from the DDL itself, so no database is needed. Only the SQL of
PostgreSQL is read so far; `dialect` does not change that. Commands of psql, such as `\set`, are skipped. A
reference names a table without its SQL schema, so a table that is in two of them cannot be named. The
columns that a table takes from another one are not read: `INHERITS (…)` and `PARTITION OF`.

A `jsonschema` source is draft-07, 2019-09 or 2020-12, as its `$schema` names it, and 2020-12 without one; another
dialect is `RIALTO-S008`.

### Remote sources

A source path may be an `https` URL. The first run fetches it and pins its SHA-256 in the lock of the contract:
`shipments.rialto.lock` next to `shipments.rialto.yaml`. **Commit that file.** Later runs read the pinned copy from the cache (`~/.cache/rialto`, or `RIALTO_CACHE`), so a
change upstream does not break them. A run without that copy, such as one on a new machine, fetches the document again. When it
has changed since, the build fails until someone accepts the new version on purpose:

```shell
rialto validate shipments.rialto.yaml
# error[RIALTO-S004] shipments.rialto.yaml:5:11 #/sources/api/path: https://… changed since it was locked in shipments.rialto.lock (K4.2)
# hint: Run `rialto sources update` (or rialtoSourcesUpdate) to accept the new version

# update it
rialto sources update shipments.rialto.yaml
# https://…/openapi.json: 3f1a… -> 9c2e…
# 1 remote source(s) updated in shipments.rialto.lock
```

`--offline` (Gradle: `--offline`) reads only the cache. Runs that work on the same contract, such as Gradle and the
command line, share the cache and change the lock under a file lock, replacing it atomically. Each contract has its
own lock, which names it under `contract`, so contracts in one directory never touch each other's pins. A lock that
cannot be read, or belongs to another contract, is an error (`RIALTO-K010`); it is never treated as an empty lock.

More: the guide [Remote sources and the lock](https://rialto.buijs.dev/docs/guides/remote-sources/)
(scenarios and edge cases) and [docs/internals/remote-sources.md](docs/internals/remote-sources.md) (how this
implementation works).

### Gradle plugin
Apply the plugin and point to a rialto contract file.
```kotlin
plugins {
    id("dev.buijs.rialto") version "<version>"
}

rialto {
    contract.set(file("contract.rialto.yaml"))
}
```

The plugin needs Java 25 or later to run Gradle, and so Gradle 9.1 or later, the first that runs on it.

The Gradle plugin adds tasks for managing the contract:

```shell
./gradlew rialtoValidate                     # fails the build on errors
./gradlew rialtoBundle                       # build/rialto/bundled.rialto.yaml
./gradlew rialtoSourcesUpdate                # accept new versions of remote sources
./gradlew rialtoExport                       # export the contract from annotated Kotlin or Java code (see below)
```

The tasks track every input (contract, fragments, local sources, migrations and the lock), so they are up to
date, or come from the build cache, until one of those changes. They support Gradle's configuration cache: the tasks
read which files a pattern of the contract matches when they run, so a new match is never missed. Gradle's
`--offline` reads remote sources from the cache only; `rialtoSourcesUpdate` cannot run with it. A run that writes the
lock, such as the first one with a new remote source, is not taken from the build cache, so the lock is always there to
commit.

| Setting | Meaning |
|---|---|
| `contract` | The contract, or the root of a contract over several files; by default `exportOutput` when there are export sources |
| `exportSources` | Annotated Kotlin or Java sources to export the contract from; not together with a `contract` of your own |
| `exportBase` | Optional: the contract the export is merged into, with what the annotations do not describe (`info`, `sources`, `mappings`, …) |
| `exportOutput` | Where the exported contract is written; by default `build/rialto/contract.rialto.yaml` |

### Export from annotated code

A contract can also be exported from annotated Kotlin or Java code (code-first), or from both in one project. The
annotations of `dev.buijs.rialto:rialto-annotations` describe the domain: its types and shapes. The export merges them
into a base contract that holds the rest, such as the sources and the mappings, writes the result and validates it
like any other contract. The annotated code compiles with Java 17 or later, and in Kotlin with Kotlin 2.2 or later;
the export runs on Java 25 or later.

```kotlin
dependencies {
    compileOnly("dev.buijs.rialto:rialto-annotations:<version>")
}

rialto {
    // the directories with the annotated Kotlin and Java sources; one that does not exist is only a warning
    exportSources.from("src/main/kotlin", "src/main/java")
    exportBase.set(file("base.rialto.yaml"))  // optional: info, sources, mappings, …
}
```

```kotlin
@Entity(aggregateRoot = true)
data class Shipment(
    @Identity val id: UUID,
    @Length(minLength = 1, maxLength = 80) val note: String?,
    @Owned @Items(minItems = 1) val lines: List<ShipmentLine>,
)
```

```java
@Entity(aggregateRoot = true)
public record Shipment(
    @Identity UUID id,
    @Length(minLength = 1, maxLength = 80) @Nullable String note,
    @Owned @Items(minItems = 1) List<ShipmentLine> lines
) {}
```

```shell
./gradlew rialtoExport      # validates the contract and writes build/rialto/contract.rialto.yaml
./gradlew rialtoValidate    # exports first, then validates the exported contract
```

With export sources, the exported contract is the `contract` of the plugin, so `rialtoValidate` and `rialtoBundle`
run `rialtoExport` first, and `rialtoSourcesUpdate` updates the lock of the base. The export pins a remote source
of the base in that lock when it is not pinned yet, so commit it. The exporter reads the annotations
from the source text with a strict parser of its own per language: the code need not compile first, and the
annotations have source retention, so the annotated code carries no Rialto dependency at runtime. Findings of the
export have the codes `RIALTO-E001` to `RIALTO-E005`.

Every annotation, the mapping of Kotlin and Java types to contract types, the base contract and what the parsers read:
[docs/annotations.md](docs/annotations.md).

### Conformance

The specification comes with test contracts: small contracts that are valid, or invalid with the codes they must be
rejected with (`# expect: RIALTO-…` in their first lines). `rialto conformance` runs a command once per test contract
and reports which it passes:

```sh
rialto conformance --spec ../rialto-spec --jobs 8 -- rialto validate {contract}
```

```text
PASS valid/minimal.yaml
PASS invalid/unknown-type.yaml
FAIL invalid/map-key.yaml: missing RIALTO-K006

21 passed, 1 failed; command: rialto validate {contract}
```

- `--spec <dir>` is a checkout of rialto-spec or its unpacked artifact: the directory that holds `examples/contracts`.
- The command after `--` is the tool under test, in any language. `{contract}` is the path of the test contract;
  without it the path comes last. The command runs in the directory of the test contract.
- A valid test contract passes when the command exits with `0`. An invalid one passes when the command exits with
  another status and its output names every expected code.
- `--jobs <n>` runs `<n>` test contracts at a time; `--verbose` prints the output of each failing run.
- The exit code is `0` when every test contract passes, and `1` otherwise. An interrupt, such as Ctrl+C, stops the
  commands that are running, and what they started, and exits with `130`.

### Library

```kotlin
when (val outcome = ContractValidator.validate(Path.of("shipments.rialto.yaml"))) {
    is Outcome.Ok -> {
        val contract: Contract = outcome.value.contract     // the typed model of the whole document
    }
    is Outcome.Nok -> {
        outcome.diagnostics.forEach(::println)
    }
}
```

Every function that can find mistakes returns an `Outcome`: `Ok` with the value and any warnings, or `Nok` with the
findings, of which at least one is an error. The value is only reachable through `Ok`, so a caller cannot go on with
the result of a step that failed.

The export from annotated code is a library function too, in `dev.buijs.rialto:rialto-export`, and does what
`rialtoExport` does:

```kotlin
val outcome = ContractExporter.export(
    sources = listOf(Path.of("src/main/kotlin")),
    base = Path.of("base.rialto.yaml"),              // or null
    output = Path.of("build/rialto/contract.rialto.yaml"),
)
```

Next to the contract, the export writes its type index, `build/rialto/contract.jvm.json`: the class of each exported
type and shape, and the constant of each enum member, for generators that write JVM code against the authored classes
([The type index](docs/annotations.md#the-type-index)).

## Documentation

| Document | What it covers |
|---|---|
| [docs/annotations.md](docs/annotations.md) | The export from annotated Kotlin or Java code: every annotation, Kotlin and Java types, the base contract, what the parsers read |
| [docs/diagnostics.md](docs/diagnostics.md) | Every diagnostic code with its requirement, and the JSON form of `validate --format json` |
| [docs/internals/](docs/internals) | How this implementation works: [validation and diagnostics](docs/internals/validation-and-diagnostics.md), [sources and references](docs/internals/sources-and-references.md), [remote sources](docs/internals/remote-sources.md), [contracts over several files](docs/internals/contracts-over-several-files.md), [types](docs/internals/types.md) |
| [CHANGELOG.md](CHANGELOG.md) | What changed for users, per release |
| [Rialto specification](https://github.com/buijs-dev/rialto-spec) | The contract format and its requirements (`K1.2`, `D2.2`, …), the source of truth |

## Architecture

| Module | Role |
|---|---|
| `rialto-core` | Everything that matters: the contract model, reading, bundling, sources, the checks and the diagnostics. Each feature has its own package under `dev.buijs.rialto.core`, and what other modules use is in the `api` package of the feature: `contract.api` (`ContractValidator`, `ContractFiles`, `ContractWriter`), `model.api`, `sources.api`, `diagnostics.api`, `document.api`, `capabilities.api`, `lock.api` and `index.api`. The rest is internal, such as `schema`, `validation`, `profiles.*` (the checks and requirements per profile) and `utilities`. |
| `rialto-io` | File helpers that several modules share and that know nothing of Rialto: atomic writes, following links, paths relative to a directory, OS messages. Package `dev.buijs.rialto.io.api`. |
| `rialto-export` | The contract from annotated code (code-first), on top of `rialto-core`. `ContractExporter` is in `dev.buijs.rialto.export.api`; the rest is internal: `dev.buijs.rialto.export` (the export) and `dev.buijs.rialto.export.jvmsource` (strict lexers and parsers of Kotlin and Java declarations). |
| `rialto-annotations` | The annotations of the export, with source retention: no runtime dependency for the annotated code. |
| `rialto-cli` | The `rialto` command; a thin layer that parses arguments and prints results, and the conformance runner behind `rialto conformance`. |
| `rialto-gradle-plugin` | Plugin `dev.buijs.rialto`; the rialto-cli commands as Gradle tasks, with their inputs tracked, and the export from annotated code. The plugin, its extension and its tasks are in `dev.buijs.rialto.gradle`, without an `api` package. |

The CLI and the plugin hold no rules of their own, so they always give the same verdict. All validation flows through
one pipeline in `ContractValidator.validate`. Each step starts only when the steps before it found no error. A source that
cannot be loaded is the exception: every check that does not read the sources still runs, so one run shows more mistakes:

```text
file ──► ContractFiles.read ──► version ──► ContractSchema ──► model (Contract)
            (bundles include)                                       │
                                                                    ▼
   Outcome<ValidContract> ◄── ContractChecks (FormatChecks, …) ◄── Sources.open
   (Ok: contract, Nok: findings)                                     (local, remote, SQL)
```

| Class | Responsibility |
|---|---|
| `ContractValidator` | Entry point: runs the pipeline, returns `Outcome<ValidContract>` |
| `ContractFiles` | Reads a root with its fragments as one document; bundling; build inputs |
| `ContractSchema` | The JSON Schema of the format (equal byte for byte to the specification's) |
| `LocatedDocument` | A YAML/JSON tree that remembers file, line and column per JSON Pointer |
| `Contract` (`model.api`) | The typed model, one to one with the document, in one file per section, each type named after its section (`Operation*`, `Storage*`, `View*`, …) |
| `Sources`, `SqlSchema` | Loading sources and resolving `<source>#<location>` references |
| `RemoteSources`, `RialtoLock`, `RialtoCache` | Fetching, pinning and caching remote sources |
| `ContractChecks`, `FormatChecks` | Rule sets over the model; each profile adds one |
| `Outcome`, `Diagnostic`, `Code` | What a step returns (`Ok` or `Nok`), a finding, and the shared table of codes |
| `ContractWriter`, `ContractMapper` | Writing the model back to YAML; the one Jackson configuration with which `rialto-core` reads and writes contracts |
| `ContractExporter` | The export from annotated code: reads the annotations, merges them into the base, writes and validates |
| `KotlinLexer`, `KotlinParser`, `JavaLexer`, `JavaParser` (`jvmsource`) | Strict readers of Kotlin's and Java's declarations, for the export; no compiler or classpath needed |

## Public API

What other modules and generators may use is public, and nothing else. The plugin `rialto-api` (in `build-logic`)
keeps it so in every module:

- **Explicit API mode:** every declaration states its visibility; what is not public is `internal` or `private`.
- **ABI dump:** `<module>/api/<module>.api` lists the public API and is checked by `check`. A change that is meant is
  written with `./gradlew updateKotlinAbi`, and shows in the diff of the pull request.
- **Packages:** every public class of the dump is in an `api` package (`dev.buijs.rialto.core.<feature>.api`,
  `dev.buijs.rialto.export.api`, `dev.buijs.rialto.io.api`), checked by `checkApiPackages`. The exceptions are `main`
  of the CLI, the Gradle plugin (`dev.buijs.rialto.gradle`), and the annotations, whose package is in the code of
  their users.

Code that another module of this repository needs, and that is no part of the purpose of its own module, goes into a
module of its own (such as `rialto-io`) rather than being made public.

## Development

The tests of `rialto-core`, `rialto-export` and `rialto-cli` read the test contracts, the JSON Schema and `contract.md`
of [rialto-spec](https://github.com/buijs-dev/rialto-spec) from its published artifact `dev.buijs.rialto:rialto-spec`, at
`rialtoSpecVersion` in `gradle.properties`, on the test classpath as the resource `/rialto-spec` (see the `rialto-spec`
plugin in `build-logic`). For a slice that changes the specification too, test against a checkout:
`./gradlew check -Prialto.spec=../rialto-spec`. The tests of the Gradle plugin have their own
contracts in `src/test/resources`; they test the tasks, not the rules.

```sh
./gradlew check kotlinStyleCheck        # tests, 100% coverage gate, the public API, style
./gradlew updateKotlinAbi               # write the ABI dumps after a change of the public API that is meant
./gradlew kotlinStyleApply              # fix style
./gradlew :rialto-cli:installDist       # build the rialto command

# the specification's conformance suite, run against the installed command (needs a checkout of rialto-spec)
rialto="$PWD/rialto-cli/build/install/rialto/bin/rialto"
"$rialto" conformance --spec ../rialto-spec --jobs 8 -- "$rialto" validate {contract}
```

- **Tests:** JUnit 6 and AssertJ; MockK only where something has to fail that no input can make fail, such as a JDK call.
- **Coverage:** `check` requires 100% of lines and branches in every module (Kover). The only exclusion is `main` of
  the CLI, which just exits with the code of `run`.
- **Build:** the `dev.buijs.conventions.settings` and `dev.buijs.kotlin-style` plugins, resolved from Maven Local or
  Repsy.

## Guide for contributors and AI agents

- **The specification is the source of truth.** Behavior follows [rialto-spec](https://github.com/buijs-dev/rialto-spec).
  Code and KDoc cite its requirement ids (`K1.2`, `P4.13`). The bundled schema and the `Code` table must equal the
  specification's; tests enforce both.
- **Add a rule as a check, not in the pipeline.** A profile's rules are a new `ContractChecks` added to
  `ContractValidator.checks`. They read the model through `CheckContext` and report through it. They never throw and
  never read files.
- **Keep the public API small.** Only what another module or a consumer such as fabrio uses is public, and it lives
  under the `api` package of its feature; everything else is `internal` or `private` (see [Public API](#public-api)). Code that a second module of
  this repository needs, and that is no part of the purpose of its module, goes into a module of its own (such as
  `rialto-io`) rather than being made public. Names group by feature: `Operation`, `OperationRest`,
  `OperationListPagination`. See `plans/code-conventies.md` in the rialto workspace.
- **Report, never throw.** Every problem with a contract becomes a `Diagnostic` with a standard code and a location.
  New codes come from the specification first.
- **Keep the CLI and the plugin thin.** Behavior belongs in `rialto-core`, or for the export in `rialto-export`, so
  both front ends stay in step. The conformance runner is the exception: only `rialto conformance` runs it, so it
  lives in `rialto-cli`.
- **Definition of done:** `./gradlew check kotlinStyleCheck` is green (tests, 100% coverage, style), the conformance
  suite passes, and public classes have KDoc that explains their purpose.

## Roadmap

Rialto reaches 1.0.0 in slices. Each slice adds one part of the specification to the specification itself, to this
tooling and to the generators.

| Slice | Scope | Adds to this repository | Status |
|---|---|---|---|
| 0 | Foundation | The whole contract format: model, reading, include and bundle, local and remote sources, format checks; `validate`, `bundle`, `sources update` | ✅ done |
| 1 | Domain and mapping | Profile checks, `jsonschema` sources, annotations, export from Kotlin and Java (`rialtoExport`) | ✅ current |
| 2 | REST and errors | Profile checks, generator API, generating from Gradle | planned |
| 3 | Persistence | Profile checks | planned |
| 4 | Query | Profile checks | planned |
| 5 | Lifecycle | Profile checks | planned |
| 6 | Auth | Profile checks | planned |
| 7 | Events | Profile checks | planned |
| 8 | Presentation | Profile checks | planned |
| 9 | Versions and compatibility | `diff` between contract versions | planned |
| 10 | Ecosystem | Generator protocol, `rialto generate`, generator pins in the lock, registry, Maven resolver | planned |
