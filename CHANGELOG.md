# Changelog

All notable changes for users of this project are documented in this file. The format is based on
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

The first release, slices 0 and 1: the whole Rialto contract format 1.0.0, with the rules of the domain and mapping
profiles.

### Requirements

- Java 25 or later, to run Rialto. The annotations of `dev.buijs.rialto:rialto-annotations` are class files of Java
  17, so the code that carries them compiles with Java 17 or later.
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
  `maxSize` `RIALTO-P021`, and a projection whose sources go round in a circle `RIALTO-K004`. So is a property that
  a projection or a shape takes of a source that does not have it, also of an enum or a union of value objects, which
  have none.
- A YAML contract or fragment with a tag beyond the core schema, an anchor, an alias or a key that is not a string is
  `RIALTO-K001` at its line (K1.11). OpenAPI and AsyncAPI sources may use all of YAML.
- Fragments and migrations without a version are read in code point order, as the specification says.
- A `rest` binding must name an OpenAPI operation, `<source>#/paths/<path>/<method>`: one that resolves to a path item
  or to an element inside an operation is `RIALTO-S002`.
- `ExternalRef`, `RestOperation`, `Sources.table` and `Sources.element` are public: a generator looks up a reference
  of a valid contract the way validation resolved it. `Contract.propertiesOf(name)` gives the properties of a type or
  shape as the checks resolve them: of a projection the property each path ends at, nullable when a property on its
  path is, and of a shape those of its source. An enum and a union of value objects have none, which is an empty
  map; null says that it cannot be told, for an unknown name or sources that go round in a circle.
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
  the key type, and `uniqueItems` compares entities by identity. Elements are equal when their JSON values are:
  numbers by their value, so `1` and `1.0` are one, also inside an array or an object. A reference
  (`relation: reference`) is written as the identity of its target, on the property itself and inside a structured
  default alike: the value of the identity property, or an object of them for a composite identity; it is null only
  when the property is nullable. A number beyond binary64, such as `1e1000`, is no default of any type. Numeric bounds and `multipleOf` are exact `BigDecimal` values in the model.
- On a shape property `minItems` and `maxItems` apply to a `list` or a `set` only: on a `map`, which is a JSON
  object, they are `RIALTO-P014`.
- `pattern` is an ECMA-262 regular expression (joni): the JSON Schema rejects one that is not (`RIALTO-K002`), and
  defaults are matched with the same engine.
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
- `ContractWriter` writes a model back to YAML. Reading that YAML gives the same model. It also gives the document
  of a model and writes a document as it is, for code that changes a contract it read and keeps what the model does
  not hold: `ContractValidator.readModel` returns the model with the document it was mapped from.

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

**Export from annotated code** (`rialto-annotations`, `rialto-export`)

- `dev.buijs.rialto:rialto-annotations` describes the domain profile in Kotlin or Java: `@Entity`, `@Value`, `@Enum`,
  `@Union`, `@Variant`, `@Projection`, `@Shape`, and the property annotations for identity, relations, constraints,
  defaults, roles and the rules of D3.6 and D3.7. They have source retention. See
  [docs/annotations.md](docs/annotations.md). The jar names its module `dev.buijs.rialto.annotations`
  (`Automatic-Module-Name`), for `import module` in Java 25.
- `ContractExporter.export(sources, base, output)`, in the module `dev.buijs.rialto:rialto-export`, reads the
  annotations from the source text, merges the types and shapes into a base contract (with its sources and mappings),
  copies the pins of its lock, writes the result and validates it. Findings of the export are `RIALTO-E001` to
  `RIALTO-E005`. A finding about a property is at the line of its name, and one about a class at the line of the
  class. A source directory that does not exist adds nothing and is a warning, `RIALTO-E005`, so a project may name
  `src/main/kotlin` and `src/main/java` and have one of them; a `.kt` or `.java` file that does not exist is an
  error.
- The remote sources of the base are pinned in the lock of the base, which the export completes before it writes
  anything: a source without a pin is fetched and pinned there, and the lock of the output is a copy. So a second
  export reads what the first one pinned, also offline, and never accepts a changed source without
  `rialto sources update`; a pin that cannot be made stops the export and leaves an earlier output as it was.
  `RemoteSources.pin(contract, mode, access)` does this for any contract, and `ContractExporter.export` takes a
  `RemoteAccess`.
- The base is kept as it is written: the export adds its types and shapes to the document of the base, so the
  extension keys of the base (`x-<generator>-<name>`, K1.8) stay at every depth, in `info`, a type or a property as
  well as at the top, and its keys stay in their order. A section the base lacks comes where the model writes it.
- The sources are read by strict parsers of Kotlin's and Java's declarations, on Windows, Linux and macOS alike. A
  project may mix both languages: a Java record may name a Kotlin class, and the other way around. Annotations
  resolve as the compiler resolves them, through the imports and after a class of that name nested where they are
  written, arguments may be constants of the sources (`const val`, or in Java `static final` fields and interface
  fields) and arithmetic on them, found where the compiler of their language finds them, and a file that does not
  read as its language is `RIALTO-E005` at its line. Each file is read once, also when the sources overlap, in the
  same order on every platform, and one that cannot be read is `RIALTO-E005` too, as is one that nests deeper than
  the parsers read. A source is UTF-8: a byte that is no part of a character is `RIALTO-E005` at its line, where a
  lenient read would replace it. A Kotlin file
  may start with a byte order mark and a Java file may end with a Control-Z, as their compilers allow, and a character
  that shows nothing is named by its code point in a finding, such as `U+FEFF`. Java reads a type annotation after
  the type parameters of a method (`<T> @Nullable T first()`) and on array dimensions (`int x @A []`), type arguments
  with a wildcard or an annotation in a constant (`new Map.Entry<?, ?>[3]`), and reads the value of a field that is
  no constant past to its `;`. Kotlin reads a line break where its grammar allows one: inside brackets, in an
  expression after an operator, `if (…)`, `else` or `in` and before the `{` of a `when (…)`, and before a primary
  constructor; it also reads a receiver in parentheses (`fun ((Int) -> Unit).twice()`), a nullable receiver of a
  function type (`Int?.(String) -> Unit`) and a type that is never null (`T & Any`).
- A Kotlin parameter without `val` or `var` declares no property, so in an exported class it is `RIALTO-E003`; a
  `vararg` is an array and an inner class of a generic class (`Holder<String>.Item`) has no contract type, both
  `RIALTO-E001`. A property without `@property` in the documentation of its class is described by the KDoc right
  before it. Java reads documentation comments in Markdown (`///`), and in both languages a code block between fences
  is kept as written, without reading a line in it that starts with `@` as a tag.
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
- `@Enum` that only the wildcard import `dev.buijs.rialto.annotations.*` brings is `kotlin.Enum` in Kotlin and
  ambiguous with `java.lang.Enum` in Java, so it is not Rialto's: it is `RIALTO-E003`, with the hint to import
  `dev.buijs.rialto.annotations.Enum` by its name. A class of the sources that another wildcard import brings beside
  an annotation of Rialto makes it ambiguous in the same way.
- Java's `import module` (JEP 511) is read as `javac` reads it: `import module dev.buijs.rialto.annotations;` brings
  the annotations, after every import with `*`, static or not, and after `java.lang`, and `import module java.base;`
  brings `UUID` and the other classes of the JDK. An annotation of Rialto that `java.lang` has a class of (`@Enum`),
  or that another module brings as well (`@Pattern` beside `java.base`), is `RIALTO-E003`, as is one beside a module,
  a static import with `*` or a package outside the sources and the JDK, whose classes the export cannot tell.
- The arguments of an annotation are held against its declaration, as Kotlin and Java hold them: one it does not
  have, one given twice, a missing one without a default, an annotation written twice, an empty string where there
  is no default, or an entry of another enum than the parameter takes is `RIALTO-E003`, with the declaration as its
  hint. Nothing is dropped without a finding.
- Each annotation goes only where the contract holds it, per the table "Where each annotation goes" in
  [docs/annotations.md](docs/annotations.md): `@Identity` only on a property of an entity, `@From` only on one of a
  projection, `@Role` and the constraints on one of a shape, only `@Decimal` on the value of a wrapper, and none on an
  enum member in the sealed form or on a parameter of a class that exports nothing. `@Decimal` is for a `BigDecimal`
  of its own, not for a `String` or a `List<BigDecimal>`. Any other placement is `RIALTO-E003`, with what the place
  takes as its hint.
- Nothing is overwritten without a finding either: two classes that export a type or a shape of one name are
  `RIALTO-E002` at the second, two annotations of a type or a shape on one class (also `@Entity` with `@Shape`) and
  two variants of one discriminator value are `RIALTO-E003`. A variant of a union with `@Projection`, `@Union` or
  `@Enum`, an enum class as a variant, and `@Entity`, `@Value`, `@Projection` or `@Shape` on an enum class are
  `RIALTO-E003` too, whatever the order of the sources.
- The shapes are held to their rules: `@Union` on a type that is not sealed and a class in the body of a sealed enum
  that does not implement it are `RIALTO-E003`, and a wrapper of a value that may be null is `RIALTO-E001`.
- What the format refuses is reported at the source, before anything is written: a collection in a collection and
  a map key that is no `string`, `uuid`, `int32`, `int64`, `date` or enum are `RIALTO-E001` (K2.12); `@Entity` without `@Identity`, `@Decimal` with a precision outside 1 to 38
  or a scale outside 0 to the precision, and `@Role` with a `provider` on any role but `APPLICATION`, or without one
  on it, are `RIALTO-E003`; and a projection of a class that exports no type, or projections whose sources go round
  in a circle, are `RIALTO-E004`, as for a shape.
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
- `@Value(wraps = true)` makes a wrapper of a class with one scalar property, in Kotlin and Java; a Kotlin
  `value class` over one scalar is one without it.
- An extensible enum is a sealed interface with a member per value and a holder of an unknown value: in Kotlin a
  `data object` per member and `data class Other`, in Java a record without components per member and
  `record Other(String wire)`.

**Gradle plugin** (`dev.buijs.rialto`)

- `rialto { exportSources.from(…); exportBase.set(…) }` registers `rialtoExport`, which writes
  `build/rialto/contract.rialto.yaml`; that contract is then the one `rialtoValidate` and `rialtoBundle` read.
  Export sources without a Kotlin or Java file export the base alone, and a directory that does not exist is a
  warning.

- `rialto { contract.set(file("contract.rialto.yaml")) }`, with the tasks `rialtoValidate`, `rialtoBundle` (to
  `build/rialto/bundled.rialto.yaml`) and `rialtoSourcesUpdate`. Gradle's `--offline` reads remote sources from the
  cache only.
- `rialtoValidate` and `rialtoBundle` track the contract, its fragments, local sources, migrations and the lock.
  They are cacheable and stay up to date until one of those changes, also with Gradle's configuration cache: a
  fragment or migration that a pattern of the contract matches later is an input of the next run.
