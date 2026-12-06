# Changelog

All notable changes for users of this project are documented in this file. The format is based on
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

The first release, slices 0 and 1: the whole Rialto contract format 1.0.0, with the rules of the domain and mapping
profiles.

### Requirements

- Java 25 or later.
- `dev.buijs.rialto:rialto-core` exposes Jackson 3 (`tools.jackson`) in its API: the model and the documents carry
  `JsonNode` values.

### Added

**Validation** (`rialto-core`)

- `ContractValidator.validate(file)` checks a contract and returns an `Outcome`: `Ok` with the valid contract (the
  typed `Contract` model, its document and its loaded sources) and any warnings, or `Nok` with every finding. It never
  throws for an invalid contract, and the model is only reachable through `Ok`.
- Every function that can find mistakes returns an `Outcome` the same way: `ContractFiles.read` and `bundle`,
  `RemoteSources.update`.
- The checks, in order: the format version, the JSON Schema of the specification, the sources, then every reference
  (types, shapes, operations, events, views, and into sources), unique names and valid type expressions, also the
  `context` of a view slot. An invalid type is `RIALTO-K006` at the property, a `binary` in a collection or without
  `maxSize` `RIALTO-P021`, and a projection whose sources go round in a circle `RIALTO-K004`.
- A YAML contract or fragment with a tag beyond the core schema, an anchor, an alias or a key that is not a string is
  `RIALTO-K001` at its line (K1.11). OpenAPI and AsyncAPI sources may use all of YAML.
- Fragments and migrations without a version are read in code point order, as the specification says.
- A `rest` binding must name an OpenAPI operation, `<source>#/paths/<path>/<method>`: one that resolves to a path item
  or to an element inside an operation is `RIALTO-S002`.
- `ExternalRef`, `RestOperation`, `Sources.table` and `Sources.element` are public: a generator looks up a reference
  of a valid contract the way validation resolved it.
- Each finding is a `Diagnostic` with a standard code (`RIALTO-K…`, `RIALTO-S…`), the requirement it enforces, a
  message, an optional hint and a location: file, line, column and JSON Pointer. The codes are the specification's. See
  [docs/diagnostics.md](docs/diagnostics.md).

**Domain and mapping profiles** (`rialto-core`)

- The rules of the domain profile: identities, union variants and discriminators, contradictory bounds and defaults,
  property rules, relations and ownership, shape constraints and the coverage of create shapes (`RIALTO-P001`,
  `P002`, `P012`, `P014`, `P038`, `P046` to `P049`).
- The rules of the mapping profile: keys, `source` paths and coverage per direction, `version: stored`, path keys,
  presence flags, and enum members and union variants that correspond only as declared (`RIALTO-P025`, `P039`,
  `P050`).
- They run when the format checks found no error; the mapping rules, which read the sources, also wait for every
  source to load.
- Defaults are checked against the declared type: a `decimal` written as a string meets the numeric bounds too, an
  `instant` is in UTC with `Z`, a `zonedDateTime` names its zone (`…+01:00[Europe/Amsterdam]`), and an enum default
  is a member, also of an extensible enum. A structured default
  fits property by property, a union default through its discriminator; a set has no equal elements, map keys fit
  the key type, and `uniqueItems` compares entities by identity. A number beyond binary64, such as `1e1000`, is no
  default of any type. Numeric bounds and `multipleOf` are exact `BigDecimal` values in the model.
- On a shape property `minItems` and `maxItems` apply to a `list` or a `set` only: on a `map`, which is a JSON
  object, they are `RIALTO-P014`.
- `pattern` is an ECMA-262 regular expression (joni): the JSON Schema rejects one that is not (`RIALTO-K002`), and
  defaults are matched with the same engine.
- A type of a known `kind` that fails the JSON Schema gets only the findings of its kind, not those of every other
  kind.
- A mapping side in an OpenAPI or AsyncAPI document is one of `#/components/schemas`, itself an object
  (`RIALTO-S007`). A `$ref` a reference reaches that points at nothing is `RIALTO-S002`; a `$ref` in data, such as a
  `default` or an `example`, is not followed. From JSON Schema 2019-09 on the keywords next to a `$ref` count.
- Mappings: two string schemas with `enum` are an enum mapping too (`RIALTO-P050`). An `enum` of another type, such
  as integers, is not, and `null` in an `enum` is no member. A shape as a side has the properties it selects, not
  every property of its source. A nullable boolean, also through `anyOf` with null, is no presence flag
  (`RIALTO-P039`); toward the source two entries never fill the same path (C5.2, `RIALTO-P025`). A projection
  property is nullable when its path can end in null, also through other projections.
- `jsonschema` sources, with their dialect (`RIALTO-S008`); references that reach a `$ref` a tool does not follow
  (`RIALTO-S006`), and references into a source of the wrong kind or a mapping side that is not a schema
  (`RIALTO-S007`).
- `Requirements.of(contract)` lists the capabilities and strategies a contract uses, per profile, as the
  `# capabilities:` line of the shared test contracts names them. A projection or shape needs what the properties it
  takes from its source need.

**Contracts over several files**

- A root lists its fragments under `include` (`*` and `**`). Every command reads the merged document, and findings
  name the fragment and line they are in.
- `ContractFiles.bundle` writes that merged document, as JSON for an output ending in `.json` and YAML otherwise, and
  moves local source paths along with it.
- `ContractFiles.inputs` lists every file a result depends on, for build tools.

**Sources**

- References into OpenAPI, AsyncAPI and JSON Schema documents (by JSON Pointer) and into SQL schemas (`table` or
  `table.column`).
- A SQL source can be a glob over migrations, applied in version order. No database is needed.
- Remote sources over `https`, pinned by SHA-256 in the lock of the contract (`shipment.rialto.lock` next to
  `shipment.rialto.yaml`, naming the contract it belongs to) and cached in
  `~/.cache/rialto` (or `RIALTO_CACHE`). A changed upstream document fails until `RemoteSources.update` (or
  `rialto sources update`) accepts it. `RemoteMode.OFFLINE` reads only the cache. A `RemoteAccess` passed to
  `ContractValidator.validate` and `RemoteSources.update` sets how sources are fetched and how long a run waits for
  the lock.
- Runs that work on the same contract change its lock under a file lock and replace it atomically. Contracts in one
  directory each have their own lock. A lock that cannot be read, or belongs to another contract, is an error
  (`RIALTO-K010`), never an empty lock. When no file lock can be created in the cache, the lock is not changed.
- A migration or cached document that cannot be read, and a cache that cannot store a fetched source, are findings
  (`RIALTO-S001`, `RIALTO-S003`); an unreadable cached copy is fetched again.

**Model**

- `Contract` and its sections mirror the document one to one, including the top-level `x-…` extension keys.
- `ContractWriter` writes a model back to YAML. Reading that YAML gives the same model.

**Command line** (`rialto-cli`)

- `rialto validate [--format json] [--offline] <contract>...`: text, or one JSON document for editors and CI.
- `rialto bundle --output <file> <contract>`.
- `rialto sources update <contract>`.
- `rialto conformance --spec <dir> [--jobs <n>] [--verbose] -- <command>...`: runs a command once per test contract of
  the specification and reports which it passes. The command can be this command line or the tool of someone else.
- Exit codes: `0` success, `1` errors or a file that cannot be written, `64` wrong usage, `70` when rialto itself
  fails.

**Conformance** (`rialto-core`)

- `Conformance.run(spec, command)` is the conformance runner as a library: one `ConformanceResult` per test contract.

**Export from annotated code** (`rialto-annotations`, `rialto-core`)

- `dev.buijs.rialto:rialto-annotations` describes the domain profile in Kotlin: `@Entity`, `@Value`, `@Enum`,
  `@Union`, `@Variant`, `@Projection`, `@Shape`, and the property annotations for identity, relations, constraints,
  defaults, roles and the rules of D3.6 and D3.7. They have source retention. See
  [docs/annotations.md](docs/annotations.md).
- `ContractExporter.export(sources, base, output)` reads the annotations from the source text, merges the types and
  shapes into a base contract (with its sources and mappings), copies the pins of its lock, writes the result and
  validates it. Findings of the export are `RIALTO-E001` to `RIALTO-E005`.
- The sources are read by a strict parser of Kotlin's declarations, on Windows, Linux and macOS alike. Annotations
  resolve through the imports as the compiler resolves them, arguments may be `const val` of the sources and
  arithmetic on them, and a file that does not read as Kotlin is `RIALTO-E005` at its line.
- An extensible enum is a sealed interface with a `data object` per member and `data class Other`.

**Gradle plugin** (`dev.buijs.rialto`)

- `rialto { exportSources.from(…); exportBase.set(…) }` registers `rialtoExport`, which writes
  `build/rialto/contract.rialto.yaml`; that contract is then the one `rialtoValidate` and `rialtoBundle` read.
  Export sources without a Kotlin file export the base alone.

- `rialto { contract.set(file("contract.rialto.yaml")) }`, with the tasks `rialtoValidate`, `rialtoBundle` (to
  `build/rialto/bundled.rialto.yaml`) and `rialtoSourcesUpdate`. Gradle's `--offline` reads remote sources from the
  cache only.
- `rialtoValidate` and `rialtoBundle` track the contract, its fragments, local sources, migrations and the lock.
  They are cacheable and stay up to date until one of those changes, also with Gradle's configuration cache: a
  fragment or migration that a pattern of the contract matches later is an input of the next run.
