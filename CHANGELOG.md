# Changelog

All notable changes for users of this project are documented in this file. The format is based on
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

The first release, slices 0 and 1: the whole Rialto contract format 1.0.0, with the rules of the domain and mapping
profiles.

### Requirements

- Java 25 or later, to run Rialto; the Gradle plugin needs Gradle 9.1 or later, the first that runs on it. The
  annotations of `dev.buijs.rialto:rialto-annotations` are class files of Java 17, so the code that carries them
  compiles with Java 17 or later. They carry the Kotlin metadata of 2.2 and need its standard library, so Kotlin code
  that carries them compiles with Kotlin 2.2 or later.
- `dev.buijs.rialto:rialto-core` exposes Jackson 3 (`tools.jackson`) in its API: the model and the documents carry
  `JsonNode` values.
- CI builds and tests every module on Linux, macOS and Windows; the coverage report holds every module with code,
  also the command line and the Gradle plugin.

### Added

**Validation** (`rialto-core`)

- `ContractValidator.validate(file)` checks a contract and returns an `Outcome`: `Ok` with the valid contract (the
  typed `Contract` model, its document and its loaded sources) and any warnings, or `Nok` with every finding. It never
  throws for an invalid contract, and the model is only reachable through `Ok`. Other code cannot create a
  `ValidContract`, so a generator that gets one can rely on it.
- Every function that can find mistakes returns an `Outcome` the same way: `ContractFiles.read` and `bundle`,
  `RemoteSources.update`.
- The checks, in order: the format version, the JSON Schema of the specification, the sources, then every reference
  (types, shapes, operations, events, views, and into sources), unique names and valid type expressions, also the
  `context` of a view slot. An invalid type is `RIALTO-K006` at the property, a `binary` in a collection or without
  `maxSize` `RIALTO-P021`, and a projection whose sources go round in a circle `RIALTO-K004`. So is a property that
  a projection or a shape takes of a source that does not have it, also of an enum or a union of value objects, which
  have none.
- Each violation of the JSON Schema is one `RIALTO-K002`, sorted by place: two types of different kinds each keep their
  own findings, and a number too large to check is a finding, not an exception.
- An action with `after: {navigate: <view>}` names a view of the contract, else it is `RIALTO-K004`. The model has
  `ViewAfter` for it, with `Reload`, `Reset` and `Navigate`, where it had a `JsonNode`.
- The `discriminator` of a stored union is a column of the table of the union, with `strategy: joined` too, else it is
  `RIALTO-S002` (K1.2).
- A contract over several files is checked for its format version first: one of another version is one `RIALTO-K003`,
  without the findings of its fragments. A fragment that has two names, such as `types.yaml` and `Types.yaml` on macOS and
  Windows or a link to it, is read once. A fragment with `info`, such as a bundle that `include` matches, is
  `RIALTO-K008` with a hint.
- A document over a limit of the JSON or YAML parser, such as a number of more than 1000 digits or more than 500 levels, is
  a finding and no longer a crash. A key that is used twice, and a second document, are reported with their line and
  column. Schemas that contain themselves through an array, and a long chain of projections, are checked in little time
  and without a stack overflow.
- A YAML contract or fragment with a tag beyond the core schema, an anchor, an alias or a key that is not a string is
  `RIALTO-K001` at its line (K1.11). OpenAPI and AsyncAPI sources may use all of YAML.
- A document that does not parse is reported at the line and column where the parser stopped, with its message on one
  line; for a source, `RIALTO-S001` says that place in its message. A byte order mark at the start is left out, in JSON
  too, and a remote source that starts with `{` is read as JSON, also when its URL does not end in `.json`.
- A contract of many fragments is merged in a time that grows with its size, no longer with its square.
- Fragments and migrations without a version are read in code point order, as the specification says. The paths of
  migrations count from the directory before the first `*`, so a bundle written among them reads them in the same order.
- The variants of a union share one identity type when the types are equal, however they are written: `map<string,int32>`
  is `map<string, int32>`.
- `Mapping.direction`, `MappingConverter.nulls` and `scope`, and `MappingProperty.onDuplicate` are the enums
  `MappingDirection`, `MappingConverterNulls`, `MappingConverterScope` and `MappingDuplicatePolicy`, where they were
  strings.
- The constant collections of the model, such as `TypeExpression.MAP_KEYS` and `ErrorStandardCodes.CATEGORIES`, cannot be
  changed from Java.
- A `rest` binding must name an OpenAPI operation, `<source>#/paths/<path>/<method>`: one that resolves to a path item
  or to an element inside an operation is `RIALTO-S002`.
- `SourceRef`, `OpenApiOperation`, `Sources.table` and `Sources.element` are public: a generator looks up a reference
  of a valid contract the way validation resolved it. `Contract.propertiesOf(name)` gives the properties of a type or
  shape as the checks resolve them: of a projection the property each path ends at, nullable when a property on its
  path is, and of a shape those of its source. An enum and a union of value objects have none, which is an empty
  map; null says that it cannot be told, for an unknown name or sources that go round in a circle.
- `Schema` is public: a generator reads a schema of a source the way the mapping checks read it (M2.8), with
  its `allOf`, `$ref`s and nullable references together, the declarations of a property merged and the keywords next
  to a `$ref` per `SchemaDialect`.
- `Schema` reads `{nullable: true, allOf: [<one schema>]}`, the way OpenAPI 3.0 writes a reference that admits
  null, as the form of a nullable reference (M2.8): the whole admits null, and the one schema applies to a value that
  is not null. It admitted no null before, when that schema has a type. Such a reference to a union is that union, so its
  mapping declares `variants` (`RIALTO-P050`). A schema that adds more than a `type` and annotations, such as
  `properties`, is a schema of its own.
- A run that is interrupted while it fetches a remote source stops with an `InterruptedException`, and the command line
  exits with 130. It no longer reports the source as `RIALTO-S003`.
- `Requirements` finds `mapping.nested` for a property with a projection or a union as its type (M4.1).
- The type index (`contract.jvm.json`) is `dev.buijs.rialto.core.index.api.TypeIndex` in `rialto-core`: its model, where
  it is (`of`), how `rialto-export` writes it and how a generator reads it (`read`), in one place.
- Each finding is a `Diagnostic` with a standard code (`RIALTO-K…`, `RIALTO-S…`), the requirement it enforces, a
  message, an optional hint and a location: file, line, column and JSON Pointer. The codes are the specification's. See
  [docs/diagnostics.md](docs/diagnostics.md).

**Domain and mapping profiles** (`rialto-core`)

- The rules of the domain profile: identities, union variants and discriminators, contradictory bounds and defaults,
  property rules, relations and ownership, shape constraints and the coverage of create shapes (`RIALTO-P001`,
  `P002`, `P012`, `P014`, `P038`, `P046` to `P049`). An identity that leads back to its own entity, directly or
  through other types, is `RIALTO-P001` too.
- The rules of the mapping profile: keys, `source` paths and coverage per direction, `version: stored`, path keys,
  presence flags, enum members and union variants that correspond only as declared, no null where the other side
  has no room for it, and values whose JSON forms correspond (`RIALTO-P025`, `P039`, `P050`, `P051`, `P052`).
- A mapping entry names each property of both sides, also a nullable one (M2.11, `RIALTO-P025`): under `properties` or
  in `ignore`, and by a path inside a property that a path goes into. Equal names do not correspond by themselves, and
  cover nothing. An entry under `properties` without `source`, `custom`, `version` or `presence` is one
  `RIALTO-K002`, which names these four keys.
- A mapping names a property of a schema exactly as the schema does, such as `first-name`, `$type` or `address.city`
  (M2.12). In a path, the longest name that the schema declares wins.
- A path key builds its property, so toward the target each required property of that type needs a path key too (M2.10,
  `RIALTO-P025`), except in a shape.
- A nested value and each pair of union variants map through a mapping of their own, in each direction the entry
  declares (M4.1): a value object, entity, projection or union whose schema is inline, or a `$ref` to a schema that
  no entry maps with it, is `RIALTO-P052`, and a pair of variants without one is `RIALTO-P050`, as is a
  discriminator value that names no schema. Between two contract types, and between two schemas of which one has
  properties, a nested value needs a mapping of its own too.
- A union variant that wraps a scalar is `RIALTO-P002`: a variant is an object, which holds the discriminator.
- An enum mapping is checked in each direction without a converter: a `converter` toward one side leaves the other
  direction to its `members` (`RIALTO-P050`, M2.4).
- A reference has the form of the identity of its entity, or of the entity itself, which then maps through a
  mapping of its own: an inline schema, or a `$ref` to a schema that no entry maps with the entity, is
  `RIALTO-P052`.
- A schema that admits only null corresponds to any value, as M3.12 checks the null; one whose types contradict,
  and so admits no value, corresponds to none (`RIALTO-P052`). A declaration that only annotates a property, such
  as a `description` in an `allOf`, does not hide the `$ref` it inherits. A value without a mapping of its own is
  reported once per pair, with what its schema lacks: a `$ref`, `items` or `additionalProperties`.
- A reference to an entity whose identity has more than one property, also a shape property sent `as: identity`, is
  sent as an object that maps through a mapping of its own with the entity (`RIALTO-P052`, M4.1); before, any object
  schema passed.
- They run when the format checks found no error; the mapping rules, which read the sources, also wait for every
  source to load.
- Defaults are checked against the declared type: a `decimal` written as a string meets the numeric bounds too, an
  `instant` is in UTC with `Z`, a `zonedDateTime` names its zone (`…+01:00[Europe/Amsterdam]`), and an enum default is
  a member, also of an extensible enum. Dates and times are written as RFC 3339 does, so `09:30:00` and not `09:30`, a
  `period` has no weeks, and `bytes` is base64 with its padding. A structured default fits property by property, a
  union default through its discriminator; a set has no equal elements, map keys fit the key type, and `uniqueItems`
  compares entities by identity. Elements are equal when their JSON values are: numbers by their value, so `1` and
  `1.0` are one, also inside an array or an object. A reference (`relation: reference`) is written as the identity of
  its target, on the property itself and inside a structured default alike: the value of the identity property, or an
  object of them for a composite identity; it is null only when the property is nullable. The variants of a union may
  call their identity differently: the identity of one of them fits, and `uniqueItems` and a `set` compare each
  element by the identity of its variant. A number beyond binary64, such as `1e1000`, is no default of a `float64`; a
  plain `decimal` has no limit. Numeric bounds and `multipleOf` are exact `BigDecimal` values in the model, also with
  an extreme exponent.
- On a shape property `minItems` and `maxItems` apply to a `list` or a `set` only: on a `map`, which is a JSON
  object, they are `RIALTO-P014`.
- `pattern` is an ECMA-262 regular expression (joni): the JSON Schema rejects one that is not (`RIALTO-K002`), and
  defaults are matched with the same engine. The forms joni reads beyond ECMA-262 are refused as well, as a client in
  JavaScript would refuse them: a group `(?` other than `(?:`, a lookaround or a named group, so inline flags such as
  `(?i)`, atomic groups and comments; a possessive quantifier such as `a*+`; and a POSIX class such as `[[:alpha:]]` or
  `[[:^alpha:]]`. The message says which form it is. A back reference by number, such as `(a)\1`, is ECMA-262 but is not
  read: the message says to name the group and write `\k<name>`.
- A type of a known `kind` that fails the JSON Schema gets only the findings of its kind, not those of every other
  kind.
- A mapping side in an OpenAPI or AsyncAPI document is one of `#/components/schemas`, itself an object
  (`RIALTO-S007`). A `$ref` a reference reaches that points at nothing is `RIALTO-S002`; a `$ref` in data, such as a
  `default` or an `example`, is not followed. From JSON Schema 2019-09 on the keywords next to a `$ref` count.
- The schemas that apply to a property of an external schema hold together, in any order (M2.8): each declaration
  of it among the schemas of an `allOf` and a `$ref`, and for each its own `allOf` and `$ref`. Its type and its
  `enum` are what all of them admit, so an `enum` next to a `$ref` narrows the one it points at and never widens it,
  and it admits null only when one of them says so and none has a `type` without it.
- Mappings: two string schemas with `enum` are an enum mapping too (`RIALTO-P050`). An `enum` of another type, such
  as integers, is not, and `null` in an `enum` is no member. A shape as a side has the properties it selects, not
  every property of its source. A nullable boolean, also through `anyOf` with null, is no presence flag
  (`RIALTO-P039`); toward the source two entries never fill the same path (C5.2, `RIALTO-P025`). A projection
  property is nullable when its path can end in null, also through other projections and through a list or set whose
  elements can be null (M3.12).
- A union mapping is checked in each direction it declares (M3.10, `RIALTO-P050`): every discriminator value of the
  side the values come from has a counterpart, and toward the source only one. That holds between two schemas with a
  `discriminator.mapping` too. The discriminator that a variant declares is its constant, so it needs no `members`.
  The same holds for a schema that is a variant of a union schema, by the `discriminator.mapping`, `oneOf` or `anyOf` of
  that union or its own `allOf`: its discriminator needs no entry, also when the contract names it differently.
- On a side of the contract, a `source` or `ignore` path resolves all the way, not only its first name (M2.8,
  `RIALTO-P025`).
- A property is mapped or ignored, never both (M2.8, `RIALTO-P025`), also when an entry maps only a part of it, such as
  `address.city` next to `ignore: [address]`. An entry with `custom: true`, `presence` or
  `version: stored` maps no value itself, so its property may be ignored. An `ignore` no longer turns off the checks of an
  entry that maps the property of that name on the other side.
- The `members` of an entry also relate the elements of a list or set and the values of a map (M3.5, `RIALTO-P050`):
  a `list<Colour>` onto an array of strings with an `enum` was accepted without them. `members`, `fallback` and
  `unknown` on a pair without an enum are an error, as they do nothing there, and a value object with `wraps: string`
  opposite an enum is an open string. A `version: stored` opposite an enum is no enum mapping.
- `type: null` without quotes in a YAML source is the type `null`, as in `oneOf: [<schema>, {type: null}]` and
  `type: [string, null]` (M2.8). It was read as no type, so the reference was not nullable and its properties were missing.
- Toward the target, two entries never fill the same property, such as `v` and `v.q` (C5.2, `RIALTO-P025`).
- In each direction a mapping declares, a property that does not admit null is never filled from one that does
  (M3.12, `RIALTO-P051`): a contract property without `nullable`, or a required property of a schema that does not
  admit null, from a `nullable` contract property or a schema that admits null, also on its path. A converter with
  `nulls: pass` for that direction, `custom: true`, a presence flag, `version: stored` and a `source` per form decide
  themselves. The test copies of the Shipment example declare `serviceCodes` and `PatchShipmentContents.lines` without
  null, as rialto-spec does.
- The values of each pair correspond by their JSON form, by the table of M3.13 (`RIALTO-P052`): a contract scalar to the
  schema types and formats of its row, such as a `uuid` to a `string` with `format: uuid` or none but not with
  `format: email`; a list or set to an array of corresponding `items`, a map to an object of corresponding
  `additionalProperties`, and a value object, entity, projection or union to an object. A value with `wraps` has the
  form of its scalar; a reference, and a shape property sent `as: identity`, the form of the identity it names, which
  the entity variants of a union share. Two contract scalars correspond when equal or `int32` and `int64`; two schemas
  when a type of each is equal or `integer` and `number`, with string formats that are equal or absent. A converter in
  each declared direction converts itself, and `json` and a schema without a `type` hold anything. An enum corresponds
  to an enum, a string and `json` only, not to a number or a boolean, and a schema with `enum` and a type other than
  `string` has the form of that type. A `string` schema with `enum` is an enum in a list or map too, whatever its
  `format`. A schema that no value fits corresponds to nothing, also not to `json` or a schema without a `type`, while an
  `integer` and a `number` in an `allOf` admit the integers, and a schema of only null needs no mapping of its own. A
  reference to an entity whose identity is a value object maps through a mapping of its own with that value object, also
  when the schema is inline. A reference has the form its identity ends in, also when that is a reference
  itself; one whose identity does not resolve is left to `P001`. `P051` and `P052` take their pairs from one place,
  `MappingPair`.
- A finding about an enum mapping or about values that do not correspond names the exact rule, such as M3.5b for a value
  without a counterpart and M3.13f for a scalar that does not fit its schema. rialto-spec has a broken and a fixed
  contract for each, and the tests check both.
- A time of day is the scalar `localTime`, as rialto-spec names it (`TypeExpression.Scalar.LOCAL_TIME`), and
  `time` is no type. A `localTime` and a `localDateTime` correspond to a `string` with `format: time-local` and
  `format: date-time-local` of the format registry of OpenAPI, or without a format, and never to `format: time` or
  `format: date-time`, which have an offset (M3.13, `RIALTO-P052`). Export writes a `java.time.LocalTime` as a
  `localTime`.
- The bounds of a shape property admit a value, together with those of its source property (D3.1, `RIALTO-P047`).
- The bounds of an `int32`, `int64` or `decimal(p,s)`, also a wrapped one, leave a value of that type (D3.1,
  `RIALTO-P047`). `minimum: 3000000000` on an `int32` does not, nor `exclusiveMinimum: 4` with `exclusiveMaximum: 5`.
- A default of a date or time type is any text that generated code reads, by the grammar of rialto-spec (D3.1, K2.13):
  also a time without seconds, an `instant` with any offset, a `zonedDateTime` without a zone or with suffix tags,
  and weeks in a `period`. Only values that every platform holds fit (K2.14): the years 0001..9999, also in UTC, an
  offset in whole minutes within ±14:00, a fixed zone that is the offset, a `period` of one sign with parts within
  ±(2^31 − 1), and a `duration` within ±(2^63 − 1) nanoseconds. The zone of a `zonedDateTime` is a name of the time
  zone database of the JVM, and its offset the offset of that zone at that clock, never corrected (K2.15). The tests
  read every vector of `examples/types/date-time-values.json`.
- In `storage`, the type and the `table` of each variant of a union are references, and the `parentKey` of an owned
  child is a column of its table, also of one in a `map` with an enum as its key.
- `jsonschema` sources, with their dialect (`RIALTO-S008`); references that reach a `$ref` a tool does not follow
  (`RIALTO-S006`), and references into a source of the wrong kind or a mapping side that is not a schema
  (`RIALTO-S007`).
- `Requirements.of(contract)` lists the capabilities and strategies a contract uses, per profile, as the
  `# capabilities:` line of the shared test contracts names them. An entry with only `fallback` or `unknown` needs
  `mapping.enum` too. A projection or shape needs what the properties it
  takes from its source need.

**REST profile** (`rialto-core`)

- Every path and query parameter of an operation belongs to a property that `parameters` names (R1.5, `RIALTO-P015`). The
  property exists on a type that the operation names, a path through a list gives the whole identity of its element, and the
  type of the property corresponds to the schema of the parameter. An object as parameter needs a mapping from its schema
  toward the type, and a query parameter of `list.wire` is not in `parameters`.
- `output: list<T>` declares `maxItems`, not above that of the API, is no list with pages, and is an array of `T` in the API (R2.7, `RIALTO-P033`).
- A `$ref` in the parameters that a path item shares is checked like every other `$ref` that `rest` reaches
  (`RIALTO-S002`, `RIALTO-S006`).

**Contracts over several files**

- A root lists its fragments under `include` (`*` and `**`). Every command reads the merged document, and findings
  name the fragment and line they are in.
- A pattern of `include`, or of an SQL source over migrations, may be written with `./` or `..`, and may name a
  directory that is a symbolic link. Only the directories it can match are read, each a few times at most however many
  `**` it has, and for `include` none outside that of the contract. One that cannot be read, or a path the file system does not take, is a finding (`RIALTO-K007`,
  `RIALTO-S001`).
- `ContractFiles.bundle` writes that merged document, as JSON for an output ending in `.json` and YAML otherwise, and
  moves local source paths along with it. A text that YAML would read as something else, such as `0x1F` or `.Inf`, is
  written between quotes. The output is replaced in one step, and one that is the contract itself, its lock, a
  fragment or a local source is refused before anything is written (`ContractFiles.refuseInput`). So is an output
  whose lock is such a file, or that is a file that the contract names but that does not exist yet.
  `ContractValidator.bundle` validates the contract first, and writes nothing when there are errors.
- A bundle with remote sources gets a lock with the pins of the contract, such as `bundled.rialto.lock`, so it reads the
  same documents (K4.1, K5.1). `RialtoLock.copy` writes it, and does the same for an export.
- `ContractFiles.inputs` lists every file a result depends on, for build tools.

**Sources**

- References into OpenAPI, AsyncAPI and JSON Schema documents (by JSON Pointer) and into SQL schemas (`table` or
  `table.column`).
- A SQL source can be a glob over migrations, applied in version order, and by path within one version. No database is
  needed. The order is the same on Windows as elsewhere: a path is compared with `/`. SQL is read as PostgreSQL writes
  it, whatever `dialect` says. A parenthesis, bracket, text, quoted name, body or comment that does not end is
  `RIALTO-S001` with the file and the line, as what follows it cannot be told apart. So is a definition in a table that
  has no name or no type. A comma in `ARRAY['a', 'b']` separates no columns, `ON DELETE SET DEFAULT` gives a column no
  default, `exclude` may be the name of a column, and a new primary key takes the place of the one a migration dropped.
  A command of psql, such as `\set ON_ERROR_STOP on`, is skipped up to the end of its line.
- Tables of one name in two SQL schemas are kept apart, so `DROP TABLE audit.orders` leaves `app.orders` as it is. A
  reference to such a name is `RIALTO-S002` with both tables in the hint (`SourceContent.Sql.ambiguous`), as a reference
  cannot name an SQL schema. `ALTER TABLE … SET SCHEMA` is read.
- A generated column is `NOT NULL` only when it is `GENERATED … AS IDENTITY`, not when it refers to a table called
  `identity`.
- The `children` and `links` of a stored projection are checked too: their `parentKey`, `order` and `ownerKey` are columns
  of the table of the child (`RIALTO-S002`).
- A finding on a `rest` per source is at the key of that source, and a key that names another source than its reference
  is `RIALTO-K004`.
- An alias in a YAML source stands for the node of its anchor. Aliases that together repeat more than 1,000,000
  elements, or that lead to themselves, are `RIALTO-S001`.
- YAML is read up to 64 MiB. `.inf` and `.nan` have no JSON form, so they are refused with their place.
- A `$ref` in a source is percent-decoded, as a URI fragment is: `#/$defs/My%20Type`.
- Remote sources over `https`, pinned by SHA-256 in the lock of the contract (`shipment.rialto.lock` next to
  `shipment.rialto.yaml`, naming the contract it belongs to) and cached in
  `~/.cache/rialto` (or `RIALTO_CACHE`). A changed upstream document fails until `RemoteSources.update` (or
  `rialto sources update`) accepts it. `RemoteMode.OFFLINE` reads only the cache. A `RemoteAccess` passed to
  `ContractValidator.validate` and `RemoteSources.update` sets how sources are fetched and how long a run waits for
  the lock. A run with an error of any kind writes nothing to the lock: it is written after the last check. An update
  or export of a contract whose `sources` do not fit the schema, such as `sources: []`, reports that and keeps every
  pin. A URL that
  several sources share is fetched once. A fetch takes at most 2 minutes and 64 MiB, else it is `RIALTO-S003`, and the
  body of an answer that is not `200` is not read. A document with a long name is cached under the end of that name, and one with
  a name that Windows keeps for a device, such as `con.json`, under `_con.json`. An
  empty `RIALTO_CACHE` or `rialto.cache` counts as not set. The scheme may be in any case, such as `HTTPS://`. A URL with
  a `*` is a remote source, not a path over migrations.
- Runs that work on the same contract and use the same cache change its lock under a file lock and replace it atomically.
  A lock without sources is removed. The lock is named after the contract as its directory lists it, so `shop.yaml` for
  `Shop.yaml` finds the same lock on macOS and Windows. Contracts in one
  directory each have their own lock. A lock that cannot be read, names a URL twice, or belongs to another contract, is
  an error (`RIALTO-K010`), never an empty lock. When no file lock can be created in the cache, the lock is not changed.
  A lock with keys that a newer version of Rialto added reads, but is never written: a run that must change it is
  `RIALTO-K010`. An export or bundle that would replace the lock of another contract, such as an output `shipment.yaml`
  next to `shipment.rialto.yaml`, is `RIALTO-K010` too. So is one that would replace a lock that cannot be read,
  such as one with a merge conflict: that lock stays, as it may be the only copy of the pins of another contract. An
  output that shares its lock with the contract, also through a linked directory, is `RIALTO-K010` when that lock has pins
  or names the contract, and else leaves it as it is.
- `RialtoLock` is made with `RialtoLock.of(root)`; its constructor and `update` are internal, as are `Position` and
  how `Sources` resolves a reference (`Sources.Resolution`).
- A migration or cached document that cannot be read, and a cache that cannot store a fetched source, are findings
  (`RIALTO-S001`, `RIALTO-S003`); an unreadable cached copy is fetched again, and an intact one is not written again.
- `Path.writeAtomically(bytes)` (`dev.buijs.rialto.io.api`, in `rialto-io`) replaces a file so that a reader sees the
  old content or the new, never a part, where the file system can rename atomically; elsewhere it falls back to a plain
  rename. The contract, its lock, the cache and the type index of an export are written so. A temporary file that
  replaces a file is for its owner only until it has the rights of that file. A pipe or device is written to
  directly. On Windows it tries again for a moment while another process has the file open. The bytes are on the disk before
  the rename, so a crash leaves the old content or the new, never an empty file. A link is followed as the file system
  follows it, also one with `..` behind a linked directory.

**Model**

- `Contract` and its sections mirror the document one to one, including the top-level `x-…` extension keys.
- The public API is in `api` packages, and only what other modules or a generator use is public. In `rialto-core` every
  feature has its own: `dev.buijs.rialto.core.contract.api` (`ContractValidator`, `ContractFiles`, `ContractWriter`),
  and `model.api`, `sources.api`, `diagnostics.api`, `document.api`, `capabilities.api`, `lock.api` and `index.api`.
  `rialto-export` and `rialto-io` have one: `dev.buijs.rialto.export.api` (`ContractExporter`) and
  `dev.buijs.rialto.io.api`. The Gradle plugin, its extension and its tasks are in `dev.buijs.rialto.gradle`. The types of the model are named after their
  section, so that what belongs together groups by name: `ContractInfo`, `Auth*`, `Property*`, `Shape*`,
  `ErrorFieldWire`, `Event*`, `Mapping*`, `Operation*` and `OperationList*`, `Storage*`, `View*`.
- Every library declares its visibility (explicit API mode) and has its public API in a dump (`api/<module>.api`) that
  the build checks, so a change of the API is never by accident.
- `ContractWriter` writes a model back to YAML. Reading that YAML gives the same model. An entity or a shape without
  properties keeps its `properties`, which the JSON Schema requires. JSON has `\n` as its line break on every platform. It also gives the document
  of a model and writes a document as it is, for code that changes a contract it read and keeps what the model does
  not hold: `ContractValidator.readModel` returns the model with the document it was mapped from.

**Command line** (`rialto-cli`)

- `rialto validate [--format json] [--offline] <contract>...`: text, or one JSON document for editors and CI.
- `rialto bundle [--offline | --no-validate] --output <file> <contract>`: validates the contract and writes it as one
  document, or writes nothing when there are errors. `--no-validate` checks the JSON Schema only and reads no sources.
- `rialto sources update <contract>`.
- `rialto conformance --spec <dir> [--jobs <n>] [--verbose] -- <command>...`: runs a command once per test contract of
  the specification and reports which it passes. The command can be this command line or the tool of someone else.
- Exit codes: `0` success, `1` errors or a file that cannot be written, `64` wrong usage, `70` when rialto itself
  fails. Every command reads its options in one pass: an unknown option, one given twice or one without its value,
  and a path the file system cannot have, are wrong usage. The first line of the output names the wrong argument. `--` ends the options. `rialto --help` (also `-h`, `help`,
  or `--help` after a command) prints the usage with exit code 0, and `rialto --version` the version. `--version` with
  another argument is wrong usage, and so is `--offline` with `--no-validate`, as that reads no sources.
- A finding in text names its file relative to the directory of the root, so two fragments with one name are told
  apart (K5.5); the Gradle plugin does the same, and so does `file` with `--format json` (`Location.fileFrom`). A
  contract that does not exist is `RIALTO-K001` in every command. The JSON is UTF-8 on every platform, whatever the
  locale of the terminal.
- An interrupted `rialto conformance` stops the commands it started, and what they started, before it ends, also on
  Ctrl+C, and its exit code is `130`. The commands of several jobs are stopped together, within 10 seconds, also
  where a sandbox refuses to list what a command started. A program given as a relative path with `\`, as on Windows, is made absolute too,
  and a timeout must be positive.

**Export from annotated code** (`rialto-annotations`, `rialto-export`)

- `dev.buijs.rialto:rialto-annotations` describes the domain profile in Kotlin or Java: `@Entity`, `@ValueObject`,
  `@Enumeration`, `@Union`, `@Variant`, `@Projection`, `@Shape`, and the property annotations for identity, relations,
  constraints, defaults, roles and the rules of D3.6 and D3.7. They have source retention and no behaviour at run
  time. Their names and arguments are the vocabulary of the annotations of rialto-spec (`docs/annotations.md`), the
  terms of the specification, such as `@Length(minLength, maxLength)` and `@Pattern(value)`; a test holds them
  against it. See
  [docs/annotations.md](docs/annotations.md). The jar names its module `dev.buijs.rialto.annotations`
  (`Automatic-Module-Name`), for `import module` in Java 25.
- `ContractExporter.export(sources, base, output)`, in the module `dev.buijs.rialto:rialto-export`, reads the
  annotations from the source text, merges the types and shapes into a base contract (with its sources and mappings),
  copies the pins of its lock, validates the result and writes it in the same way and formats as `bundle`. A result with
  errors leaves an earlier output as it is: it goes to a file next to it, `<name>.rejected.rialto.yaml`. A finding about
  an exported type or shape points at its class or property in the source, and one about the base at that file. Findings
  of the export are `RIALTO-E001` to `RIALTO-E005`. A finding about a property is at the line of its name, and one about
  a class at the line of the class. A source directory that does not exist adds nothing and is a warning, `RIALTO-E005`,
  so a project may name `src/main/kotlin` and `src/main/java` and have one of them; a `.kt` or `.java` file that does
  not exist is an error.
- An output is refused when it, its rejected file, its type index or one of their locks is one of the Kotlin or Java
  sources, or a file that the base is read from. So is one that is the same file as its rejected file, through a link. A
  lock of a newer version next to the rejected file stays. A rejected file whose lock would be that of another contract, such as `shop.rejected.json`, is
  `RIALTO-K010`, and that lock stays.
- The export follows symbolic links to directories, and a directory that cannot be read is `RIALTO-E005`. A constant or
  class that the code cannot see, such as one that is `private` in another file, is passed over as the compiler does.
- Next to the exported contract, the export writes its type index, `<name>.jvm.json`: per exported type and shape the
  qualified name of its class, and per enum member its constant, object or record, with the holder of an unknown
  value of an extensible enum. A generator of JVM code reads the authored names from it; it is not part of the
  contract. `ContractExporter.typeIndexOf(output)` gives its path, and `rialtoExport` declares it as an output. It is
  replaced atomically, as the contract is, so a generator never reads a part of it; it is written first, so a failure
  between the two leaves a newer index next to the contract before it, never a contract with types it lacks. See
  [docs/annotations.md](docs/annotations.md#the-type-index).
- The remote sources of the base are pinned in the lock of the base, which the export completes before it writes
  anything: a source without a pin is fetched and pinned there, and the lock of the output is a copy. So a second
  export reads what the first one pinned, also offline, and never accepts a changed source without
  `rialto sources update`; a pin that cannot be made stops the export and leaves an earlier output as it was.
  `RemoteSources.pin(contract, mode, access)` does this for any contract, and `ContractExporter.export` takes both as
  `RemoteReads(mode, access)`.
- The base is kept as it is written: the export adds its types and shapes to the document of the base, so the
  extension keys of the base (`x-<generator>-<name>`, K1.8) stay at every depth, in `info`, a type or a property as
  well as at the top, and its keys stay in their order. A section the base lacks comes where the model writes it.
- The sources are read by strict parsers of Kotlin's and Java's declarations, on Windows, Linux and macOS alike. A
  project may mix both languages: a Java record may name a Kotlin class, and the other way around. Annotations resolve
  as the compiler resolves them, through the imports and after a class of that name nested where they are written,
  arguments may be constants of the sources (`const val`, or in Java `static final` fields and interface fields) and
  arithmetic on them, found where the compiler of their language finds them, and a file that does not read as its
  language is `RIALTO-E005` at its line. Each file is read once, also when the sources overlap, in the same order on
  every platform, and one that cannot be read is `RIALTO-E005` too, as is one that nests deeper than the parsers read. A
  source is UTF-8: a byte that is no part of a character is `RIALTO-E005` at its line, where a lenient read would
  replace it. A Kotlin file may start with a byte order mark and a Java file may end with a Control-Z, as their
  compilers allow, and a character that shows nothing is named by its code point in a finding, such as `U+FEFF`. Java
  reads a type annotation after the type parameters of a method (`<T> @Nullable T first()`) and on array dimensions
  (`int x @A []`), type arguments with a wildcard or an annotation in a constant (`new Map.Entry<?, ?>[3]`), and reads
  the value of a field that is no constant past to its `;`. Kotlin reads a line break where its grammar allows one:
  inside brackets, in a type, before the name of a declaration, in an expression after an operator, `if (…)`, `else` or
  `in` and before the `{` of a `when (…)`, and before a primary constructor, also one with modifiers or annotations. It
  also reads an annotation in an expression, a receiver with an annotation or in parentheses
  (`fun ((Int) -> Unit).twice()`), `where` on a property, any expression as the delegate of a class
  (`: Map<K, V> by HashMap<K, V>()`), a nullable receiver of a function type (`Int?.(String) -> Unit`), an annotation
  before a function type (`@Composable () -> Unit`) and a type that is never null (`T & Any`).
- The properties of a Kotlin class include those of the primary constructors of its superclasses, the topmost first,
  with their annotations and KDoc; an overridden one is one property, as the subclass declares it. So every variant of
  `@Union sealed class Payment(val amount: Int)` has `amount`. A superclass outside the sources is `RIALTO-E003`. A
  property in the body of a class is never exported.
- `@Default` keeps a number as it is written (`1.10`, and more digits than a double has), exports an empty `[]` or
  `{}`, and refuses an object that has a key twice. An earlier export may change in those defaults.
- An annotation of Rialto on a class inside code, such as the body of a function, is `RIALTO-E003`, as that class is
  not exported. So is a member of an enum in the sealed form without a `wire` of its own where the enum gives one.
- A Kotlin parameter without `val` or `var` declares no property, so in an exported class it is `RIALTO-E003`; a
  `vararg` is an array and an inner class of a generic class (`Holder<String>.Item`) has no contract type, both
  `RIALTO-E001`. A property without `@property` in the documentation of its class is described by the KDoc right
  before it. Java reads documentation comments in Markdown (`///`), and in both languages a code block between fences
  is kept as written, without reading a line in it that starts with `@` as a tag; in Javadoc neither is such a line
  inside an inline tag, such as `<pre>{@code … }</pre>`.
- A type is the class its name stands for where it is written, as the compiler finds it, not any class of its
  simple name: a class of the sources first, then a scalar or a collection by the qualified name its imports give,
  also the default imports of the language, then a type of the base. A class of the sources that exports no type is
  `RIALTO-E001` with a hint to annotate it, so `shipping.Address` is never an exported `billing.Address`, and a
  class `shop.Duration` of the sources or `kotlin.time.Duration` is no `duration`. The variants of a union and
  the members of an enum in the sealed form are the classes whose supertypes name it, so a class that implements
  another interface of the same name is no variant. An enum class is exported only when a property names it, so two
  enum classes of one name are `RIALTO-E002` only when both are used. A class literal of `@Shape` and `@Projection`
  names the class it stands for. A class of the package without a name is found from that package or through an
  import by its name, so a name that an import gives to a class outside the sources never finds it. A built-in class
  of Kotlin (`String`, `List`, `Enum`) goes before a class imported with `*`, and in Java a public class of
  `java.lang` makes one of its name imported with `*` ambiguous, as for their compilers.
- A type parameter and a Kotlin `typealias` are found where their compiler finds them, hide a class of their name
  there, and are no type of the contract: `data class Box<String>(val text: String)` and a `String` beside
  `typealias String = Int` are `RIALTO-E001`, with a hint that names what the name is, and no longer a `string`. An
  alias is no annotation of Rialto, no `source` of a shape or projection and no type of a constant either.
- A class of the sources that another wildcard import brings beside an annotation of Rialto makes it ambiguous, as
  in Kotlin and Java: it is `RIALTO-E003`, with the hint to import the annotation by its name. No annotation has the
  name of a class that Kotlin or Java imports by default, so the wildcard import brings all of them.
- Java's `import module` (JEP 511) is read as `javac` reads it: `import module dev.buijs.rialto.annotations;` brings
  the annotations, after every import with `*`, static or not, and after `java.lang`, and `import module java.base;`
  brings `UUID` and the other classes of the JDK. An annotation of Rialto that another module brings as well
  (`@Pattern` beside `java.base`) is `RIALTO-E003`, as is one beside a module,
  a static import with `*` or a package outside the sources and the JDK, whose classes the export cannot tell.
- A Kotlin `typealias` with the name of an annotation makes that name ambiguous in the same way, so a class under
  `@Entity` is not left out without a finding.
- A number that starts with a dot (`.5`) is read as a number in Kotlin too, and an `in` or `out` may stand before a
  function type, an annotation or a line break (`List<out (Int) -> Unit>`).
- In a Markdown comment of Java, a `{@` in a code block opens no inline tag, so a `@param` after it is read.
- One string for `members` by its name (`members = "shipped"`) is `RIALTO-E003` in Kotlin, which needs an array there. In
  Java it is still an array of one.
- The arguments of an annotation are held against its declaration, as Kotlin and Java hold them: one it does not
  have, one given twice, a missing one without a default, an annotation written twice, an empty string where there
  is no default, or an entry of another enum than the parameter takes is `RIALTO-E003`, with the declaration as its
  hint. Nothing is dropped without a finding.
- Each annotation goes only where the contract holds it, per the table "Where each annotation goes" in
  [docs/annotations.md](docs/annotations.md): `@Identity` and `@Owned` only on a property of an entity (a value object
  owns nothing, D2.4), `@Source` only on one of a projection, `@Role` and the constraints on one of a shape, only
  `@Decimal` on the value of a wrapper, and none on an enum member in the sealed form or on a parameter of a class that
  exports nothing. `@Decimal` is for a `BigDecimal` of its own, not for a `String` or a `List<BigDecimal>`. Any other
  placement is `RIALTO-E003`, with what the place takes as its hint.
- Nothing is overwritten without a finding either: two classes that export a type or a shape of one name are
  `RIALTO-E002` at the second, two annotations of a type or a shape on one class (also `@Entity` with `@Shape`) and
  two variants of one discriminator value are `RIALTO-E003`. A variant of a union with `@Projection`, `@Union` or
  `@Enumeration`, an enum class as a variant, and `@Entity`, `@ValueObject`, `@Projection` or `@Shape` on an enum
  class are `RIALTO-E003` too, whatever the order of the sources.
- The shapes are held to their rules: `@Union` on a type that is not sealed and a class in the body of a sealed enum
  that does not implement it are `RIALTO-E003`, and a wrapper of a value that may be null is `RIALTO-E001`.
- What the format refuses is reported at the source, before anything is written: a collection in a collection and a map
  key that is no `string`, `uuid`, `int32`, `int64`, `date` or enum are `RIALTO-E001` (K2.12); `@Entity` without
  `@Identity`, `@Decimal` with a precision outside 1 to 38 or a scale outside 0 to the precision, and `@Role` with a
  `provider` on any role but `APPLICATION`, or without one on it, are `RIALTO-E003`; and a projection of a class that
  exports no type, or projections whose sources go round in a circle, are `RIALTO-E004`, as for a shape.
- A `value class` over anything but a scalar, such as `List<String>` or another wrapper, is `RIALTO-E003`, not a
  value with one property: a serializer writes a value class as the value it wraps. An annotated class or a variant
  that is `abstract` or `sealed` is `RIALTO-E003`, so a `sealed class Voucher : Payment` is not exported as a variant
  in place of its subclasses.
- A shape or projection is held against its source, also a type of the base: a shape property the source does not
  have, a projection path that ends at no property, a type that differs from that of the source, and a nullability
  that differs from it are `RIALTO-E003`. A projection property is nullable exactly when a property on its path is; a
  shape property may be nullable only where its source property is, or in a partial shape.
- A constant has the value its compiler gives it, of the type it gives it: Kotlin and Java compute in `Int`, `Long`,
  `Float` or `Double` as the JVM does, so `2147483647 + 1` overflows to `-2147483648` and `0.1 + 0.2` is
  `0.30000000000000004`, and a number in a string is written as they write it, `"${2f}"` as `"2.0"`. Java converts a
  constant to the type of its field (`char C = 65` is `'A'`, `double D = 1` is `1.0`) and takes a `char` as a number;
  only a field of a primitive type or `String` is a constant. An `Int` argument takes a `char`, `byte` or `short` in
  Java, and only an `Int` in Kotlin. A whole number divided by 0, an operator its values do not have (`1 + "a"` in
  Kotlin), and a value the declared type does not hold are `RIALTO-E003` with the reason; an unsigned literal and a
  Java cast are not read.
- In Java, an annotated type is a record, a component is nullable with any annotation named `Nullable`, and a Java
  `enum` is a closed enum. `Optional` and a nullable primitive are `RIALTO-E001`.
- The names of the contract are those written in the code: the export reads no annotation of a serializer, such as
  `@JsonProperty`, `@SerialName`, `@Transient` or `@JsonIgnore`.
- `@ValueObject(wraps = true)` makes a wrapper of a class with one scalar property, in Kotlin and Java; a Kotlin
  `value class` over one scalar is one without it. An abstract or sealed wrapper is `RIALTO-E003`, as any value.
- In Java, `Sub.Nested` also finds a class nested in a supertype of `Sub`, as `javac` does; Kotlin does not.
- An extensible enum is a sealed interface with a member per value and a holder of an unknown value: in Kotlin a
  `data object` per member and `data class Other`, in Java a record without components per member and
  `record Other(String wire)`. The `wire` of `Other` is a `String` as its name stands for it where it is written:
  also through an import alias, and not when a class of the sources is called `String`.

**Gradle plugin** (`dev.buijs.rialto`)

- `rialto { exportSources.from(…); exportBase.set(…) }` registers `rialtoExport`, which writes
  `build/rialto/contract.rialto.yaml`; that contract is then the one `rialtoValidate` and `rialtoBundle` read.
  Export sources without a Kotlin or Java file export the base alone, and a directory that does not exist is a
  warning.

- `rialto { contract.set(file("contract.rialto.yaml")) }`, with the tasks `rialtoValidate`, `rialtoBundle` (to
  `build/rialto/bundled.rialto.yaml`) and `rialtoSourcesUpdate`. `rialtoBundle` fails on a contract with errors.
  Gradle's `--offline` reads remote sources from the cache only.
- `rialtoValidate` and `rialtoBundle` track the contract, its fragments, local sources, migrations and the lock.
  They are cacheable and stay up to date until one of those changes, also with Gradle's configuration cache: a
  fragment or migration that a pattern of the contract matches later is an input of the next run, and so is a file
  that moved to another directory, or two files with one name that swap their contents. A task registered by hand, of the type of one of these, derives those inputs from its
  contract too. The name of a bundle and of an exported contract are inputs too, and their locks are outputs.
- A run that writes the lock, such as the first one with a new remote source, is never taken from the build cache:
  `RemoteSources.isPinned` tells whether the lock pins exactly the remote sources of a contract.
- `rialtoSourcesUpdate` says that it has nothing to do for an export without a base, and fails with `--offline`. A
  build without a contract fails with a message that names `rialto.contract` and `rialto.exportSources`. So does a build
  that sets both, unless the contract is the file of `exportOutput`.
