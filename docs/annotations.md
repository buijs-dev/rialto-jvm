# Annotations and export

A contract can be written by hand, or exported from annotated Kotlin or Java code (code-first). The annotations of
`dev.buijs.rialto:rialto-annotations` describe the domain: the `types` and the `shapes` of the domain profile. The
exporter merges them into a base contract that holds the rest, such as `sources` and `mappings` (mixed authoring),
writes the result and validates it like any other contract (C8.1). A project may mix both languages: a Java record
may name a Kotlin class, and the other way around.

The exporter reads the annotations from the source text. The code need not compile first, but it must read as
Kotlin or Java (see [Reading the sources](#reading-the-sources)). The annotations have source retention: they never
end up in a class file, so the annotated code carries no Rialto dependency at runtime.

The annotations exist only to export a contract: they have no behaviour at run time, and they belong on the core
models of the domain. Validation at the edge, such as Bean Validation on a REST model, comes from the code that a
generator makes from the contract; the exporter reads no annotation of such a library. Their names are the
[vocabulary of the annotations](https://rialto.buijs.dev/docs/annotations/) of the specification, the same in every
language: each is a term of the specification, such as `@Length(minLength, maxLength)` for the keys `minLength` and
`maxLength`, and a test of this repository holds the annotations against that vocabulary.

```kotlin
dependencies {
    compileOnly("dev.buijs.rialto:rialto-annotations:<version>")
}
```

The annotations are class files of Java 17, so the annotated code compiles with Java 17 or later, in Kotlin and in
Java. In Kotlin it compiles with Kotlin 2.2 or later: the annotations carry the metadata of 2.2 and need the standard
library of 2.2. The export itself, like the other tools of Rialto, runs on Java 25 or later.

## Gradle

```kotlin
plugins {
    id("dev.buijs.rialto") version "<version>"
}

rialto {
    // the directories with the annotated Kotlin and Java sources; one that does not exist is only a warning
    exportSources.from("src/main/kotlin", "src/main/java")

    // optional: the base contract, with what the annotations do not describe, such as info, sources and mappings
    exportBase.set(file("base.rialto.yaml"))

    // optional: where the exported contract is written; this is the default
    exportOutput.set(layout.buildDirectory.file("rialto/contract.rialto.yaml"))
}
```

### Tasks

```shell
./gradlew rialtoExport      # exports the contract, writes it and validates it
./gradlew rialtoValidate    # runs rialtoExport first, then validates the exported contract
./gradlew rialtoBundle      # runs rialtoExport first, then bundles the exported contract
```

`rialtoExport` reads the sources, merges their types and shapes into the base, validates the result and writes it to
`exportOutput`. An error fails the task; a warning never does.

Next to the contract it writes the [type index](#the-type-index), `contract.jvm.json` for `contract.rialto.yaml`.

A result that is not valid never takes the place of an earlier export or its type index. It is written next to `exportOutput`, as
`contract.rejected.rialto.yaml` for `contract.rialto.yaml`. A finding about an exported type or shape points at its class
in the source, or at the line of the property; one about something of the base points at the line of the rejected file.
The next export that succeeds removes it.

With `exportSources`, the plugin needs no `contract`: the exported contract is its contract. So `rialtoValidate` and
`rialtoBundle` run `rialtoExport` first, and then read what it wrote. Setting both is an error, also with
`-x rialtoExport`, unless `contract` is the file of `exportOutput`. What you write by hand goes in `exportBase`.

The export refuses an `exportOutput` that would replace a file it reads: a Kotlin or Java source, the base, or a fragment
or local source of the base. The same goes for its type index, its rejected file and the locks next to them. A rejected
file that is a link to `exportOutput` is refused too.

Gradle runs `rialtoExport` again only after one of its inputs has changed: a source file, the base, or a file the
base depends on, which is its lock, a fragment or a local source. Until then the task is up to date, or its output
comes from the build cache. A run that writes the lock of the base is not cached, so that lock is always there to commit.

### Missing and empty sources

- A directory is read with the directories below it, also those behind a symbolic link. A directory that cannot be read is
  `RIALTO-E005`.
- A source directory that does not exist adds nothing and is a warning, `RIALTO-E005`; the export goes on. So a
  build may name both `src/main/kotlin` and `src/main/java`, also in a project that has only one of them.
- Sources without a `.kt` or `.java` file, such as an empty directory, export no types: the exported contract is
  the base alone.

### Remote sources of the base

The remote sources of the base are pinned in the lock of the base: `base.rialto.lock`, next to `base.rialto.yaml`.

- `rialtoExport` pins a remote source that this lock does not pin yet, as a validation does. Then it copies the
  lock to the exported contract, as `build/rialto/contract.rialto.lock`.
- `rialtoSourcesUpdate` fetches the remote sources of the base again and writes their new pins in the lock of the
  base. Without a base it has nothing to do, and with Gradle's `--offline` it fails, as it only fetches.
- **Commit the lock of the base.** Every later export then reads the documents it pins, and with Gradle's
  `--offline` it reads them from the cache alone.

[The base contract](#the-base-contract) says more about the base and its lock.

### From code

`ContractExporter.export(sources, base, output)` in `rialto-export` does what `rialtoExport` does, and returns an
`Outcome`. The output is JSON when its name ends in `.json`, and YAML otherwise. It cannot be the base or a file the
base is made of: that is an `IOException`, and nothing is written.

## Example

```kotlin
import dev.buijs.rialto.annotations.Decimal
import dev.buijs.rialto.annotations.Default
import dev.buijs.rialto.annotations.Entity
import dev.buijs.rialto.annotations.Identity
import dev.buijs.rialto.annotations.Items
import dev.buijs.rialto.annotations.Length
import dev.buijs.rialto.annotations.Owned
import dev.buijs.rialto.annotations.Pattern
import dev.buijs.rialto.annotations.Phase
import dev.buijs.rialto.annotations.Range
import dev.buijs.rialto.annotations.Reference
import dev.buijs.rialto.annotations.RequiredWhen
import dev.buijs.rialto.annotations.Role
import dev.buijs.rialto.annotations.RoleKind
import dev.buijs.rialto.annotations.Shape
import dev.buijs.rialto.annotations.ValueObject
import java.math.BigDecimal
import java.util.UUID

@ValueObject
@JvmInline
value class WarehouseId(val value: UUID)

@Entity(aggregateRoot = true)
data class Warehouse(
    @Identity val id: WarehouseId,
    @Length(minLength = 1, maxLength = 80) val name: String,
)

/** An amount in one currency. */
@ValueObject
data class Money(
    @Decimal(precision = 12, scale = 2) @Range(minimum = "0") val amount: BigDecimal,
    @Pattern("^[A-Z]{3}$") val currency: String,
)

enum class Status { open, shipped }

/**
 * A shipment from a warehouse.
 *
 * @property lines What it carries.
 */
@Entity(aggregateRoot = true)
data class Shipment(
    @Identity val id: UUID,
    @Reference val warehouse: WarehouseId,
    @Owned @Items(minItems = 1) val lines: List<ShipmentLine>,
    val price: Money,
    @Default(value = "\"open\"", phase = Phase.BUSINESS) val status: Status,
    @RequiredWhen("status", "shipped") val trackingCode: String?,
)

@Entity
data class ShipmentLine(
    @Identity val id: UUID,
    @Range(exclusiveMinimum = "0") val quantity: Int,
)

/** A shipment as the caller sends it. */
@Shape(source = Shipment::class)
data class NewShipment(
    @Role(RoleKind.APPLICATION, provider = "newShipmentId") val id: UUID,
    val warehouse: WarehouseId,
    val price: Money,
)
```

These classes export the types `WarehouseId`, `Warehouse`, `Money`, `Status`, `Shipment` and `ShipmentLine`, and the
shape `NewShipment`. `Status` needs no annotation: `Shipment` refers to it. The sections below describe each
annotation.

### In Java

The same domain in Java exports the same contract. An annotated type is a record, whose components are its
properties; each public type goes in a file of its own, as Java wants it.

```java
import dev.buijs.rialto.annotations.Decimal;
import dev.buijs.rialto.annotations.Default;
import dev.buijs.rialto.annotations.Entity;
import dev.buijs.rialto.annotations.Identity;
import dev.buijs.rialto.annotations.Items;
import dev.buijs.rialto.annotations.Length;
import dev.buijs.rialto.annotations.Owned;
import dev.buijs.rialto.annotations.Pattern;
import dev.buijs.rialto.annotations.Phase;
import dev.buijs.rialto.annotations.Range;
import dev.buijs.rialto.annotations.Reference;
import dev.buijs.rialto.annotations.RequiredWhen;
import dev.buijs.rialto.annotations.Role;
import dev.buijs.rialto.annotations.RoleKind;
import dev.buijs.rialto.annotations.Shape;
import dev.buijs.rialto.annotations.ValueObject;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@ValueObject(wraps = true)
public record WarehouseId(UUID value) {}

@Entity(aggregateRoot = true)
public record Warehouse(
    @Identity WarehouseId id,
    @Length(minLength = 1, maxLength = 80) String name
) {}

/** An amount in one currency. */
@ValueObject
public record Money(
    @Decimal(precision = 12, scale = 2) @Range(minimum = "0") BigDecimal amount,
    @Pattern("^[A-Z]{3}$") String currency
) {}

public enum Status { open, shipped }

/**
 * A shipment from a warehouse.
 *
 * @param lines What it carries.
 */
@Entity(aggregateRoot = true)
public record Shipment(
    @Identity UUID id,
    @Reference WarehouseId warehouse,
    @Owned @Items(minItems = 1) List<ShipmentLine> lines,
    Money price,
    @Default(value = "\"open\"", phase = Phase.BUSINESS) Status status,
    @RequiredWhen(property = "status", members = "shipped") @Nullable String trackingCode
) {}

@Entity
public record ShipmentLine(
    @Identity UUID id,
    @Range(exclusiveMinimum = "0") int quantity
) {}

/** A shipment as the caller sends it. */
@Shape(source = Shipment.class)
public record NewShipment(
    @Role(value = RoleKind.APPLICATION, provider = "newShipmentId") UUID id,
    WarehouseId warehouse,
    Money price
) {}
```

A wrapper is `@ValueObject(wraps = true)` on a record with one component of a scalar type, where Kotlin writes a
`value class`. A component is nullable with an annotation `Nullable` (see [Properties](#properties)).

## Reading the sources

The exporter reads every `.kt` and `.java` file of the sources, each with a parser of its own for the declarations of
its language, on every platform alike. It needs no compiler and no classpath, and it reads exactly, or not at all:
there is no guessing. Each file is read once, also when the sources overlap, such as a directory and a file in it. A
`.kt` or `.java` file that is given but cannot be read, such as one that does not exist, is `RIALTO-E005`; a directory
that does not exist is a warning (see [Gradle](#gradle)).

A source is UTF-8, the encoding Kotlin reads and Java reads by default: a byte that is no part of a character in
UTF-8 is `RIALTO-E005` at its line, never read as something else. A Kotlin file may start with a byte order mark, and
a Java file may end with a Control-Z, as their compilers allow.

### Annotations

An annotation is Rialto's when Kotlin or Java would resolve it to `dev.buijs.rialto.annotations`, so `@Entity` of
`jakarta.persistence` is never taken for Rialto's `@Entity`. A file names the annotations in one of these ways:

```kotlin
import dev.buijs.rialto.annotations.*                    // @Entity, @ValueObject, …
import dev.buijs.rialto.annotations.Entity               // @Entity
import dev.buijs.rialto.annotations.Entity as Aggregate  // @Aggregate

@dev.buijs.rialto.annotations.ValueObject                // without an import
data class Money(val amount: BigDecimal)
```

As in Kotlin and Java, a name can stand for another class than Rialto's:

- A class of the sources with the name of an annotation goes before Rialto's when it is nested in the class the
  annotation is written in or in one around it, also when that class inherits it, or when it is a class of the
  file's own package, which goes before a wildcard import. An annotation on a class is not in the body of that
  class, so it does not see what the class nests.
- A class or `typealias` of that name that another wildcard import brings beside Rialto's makes the name ambiguous,
  which neither language compiles: `RIALTO-E003`, with a hint to import Rialto's by its name.
- A wildcard import brings in only the annotations Rialto has: `@Deprecated`, `@JvmInline` or `@Override` stay
  those of Kotlin and Java.

An annotation that the file does not import from Rialto belongs to another library, or does not compile: the
exporter skips it.

No annotation of Rialto has the name of a class that Kotlin or Java imports by default, such as `Enum`
([naming](https://rialto.buijs.dev/docs/annotations/#naming), rule 5), so the wildcard import brings all of them.
Java imports the same way, without an alias:

```java
import dev.buijs.rialto.annotations.*;          // @Entity, @ValueObject, …
import dev.buijs.rialto.annotations.Entity;     // @Entity
```

Java 25 can also import the module: the jar of `rialto-annotations` names it `dev.buijs.rialto.annotations`
(`Automatic-Module-Name`), for the module path:

```java
import module dev.buijs.rialto.annotations;  // @Entity, @ValueObject, …
```

A module import is the weakest import, as in `javac`: every import with `*`, static or not, goes before it,
`java.lang` included, and two modules that bring a class of one name make that name ambiguous. For an annotation
that only the module import brings, that means:

- with `import java.util.regex.*;` beside it, `@Pattern` is `java.util.regex.Pattern`, not Rialto's: the exporter
  skips it;
- with `import module java.base;` beside it, `@Pattern` is ambiguous with that class, which `javac` refuses:
  `RIALTO-E003`;
- with an import the exporter cannot look into, the annotation may be another class: `RIALTO-E003` as well. The
  exporter knows the modules and packages of the JDK it runs on, and the packages of the sources. It cannot tell
  what another module, a package outside both, or the class of a static import may bring.

Import the annotation by its name, which goes before all of these. A type follows the same rules: with
`import module java.base;`, `UUID` is `java.util.UUID`, and a type the exporter cannot tell has no contract type
(`RIALTO-E001`).

### Arguments

An argument is what Kotlin accepts in an annotation: a constant. The exporter computes it as the compiler does:

- literals: strings (also raw strings and templates), characters, numbers (`0x1F`, `0b11`, `1_000L`, `1.5`, `2e3`,
  `2f`), `true`, `false` and `null`; an unsigned number, `1u`, is not read, and is `RIALTO-E003`;
- the `const val` of the sources, at the top level, in an `object` or in a `companion object`, by its name
  (`MAX`), in its class (`Limits.MAX`) or with its package (`example.Limits.MAX`), where Kotlin finds it (see
  [Constants](#constants));
- `+` of a string and a value, `"a" + 1`, the arithmetic `+ - * / %` and the signs `-` and `+` of numbers, and `+`
  and `-` of a `Char` and an `Int`, each in the type Kotlin gives it (see [Values](#values));
- arrays, `["a", "b"]` or `arrayOf("a", "b")`, also spread into the members of `@RequiredWhen` and `@AbsentWhen`
  with `*`: `@RequiredWhen("status", *arrayOf("shipped", "delivered"))`. By name the members are always an array,
  `members = ["shipped"]`, as Kotlin refuses one string there; class literals, `Address::class`; enum
  entries, `RoleKind.APPLICATION`, by the name of their enum as the file imports it, or by their own name,
  `APPLICATION`, when an import brings it. An entry of another enum is `RIALTO-E003`.

In Java, an argument is a constant as Java writes it:

- literals as above, with text blocks and octal numbers (`010` is 8), and `float` with `f`;
- the `static final` fields of any class and the fields of an interface, by the same names, also when a static
  import names them (`import static example.Limits.MAX;`), where Java finds them (see [Constants](#constants));
- `+` of a string and a value on either side, as in `1 + "a"`, and the arithmetic and signs of numbers, of which a
  `char` is one, each in the type Java gives it (see [Values](#values)); a cast, `(int) 1.5`, is not read, and is
  `RIALTO-E003`;
- arrays, `{"a", "b"}`, or one element without braces, `members = "shipped"`; class literals, `Address.class`;
  enum entries as above, by their own name only through a static import.

Only the argument `value` goes without its name, as Java allows: `@Pattern("^[A-Z]+$")`, `@Variant("free")`,
`@Role(RoleKind.APPLICATION)`. Every other argument is named: `@Length(maxLength = 80)`,
`@RequiredWhen(property = "status", members = "shipped")`.

A constant that is not in the sources, such as one of a library, or a call is `RIALTO-E003`, as is an argument of
the wrong kind: `@Length(maxLength = "80")`.

#### Constants

A name in an argument is found as the compiler of its language finds it: the same name can mean another constant in
another file, and the one the compiler takes is the one exported. Where the compiler finds none, or two, the export
does neither, and the argument is `RIALTO-E003`. Both compilers pass over a constant that the name cannot see and look further, and
so does the export: a `private` one of another file, class or superclass, and in Java also one without `public` of
another package.

In Kotlin, a name is looked up in this order; the first place that has it wins:

1. the class the annotation is in: a parameter sees its own `companion object`, that of a superclass and the static
   fields of a Java superclass, but not the companion of an interface; then every enclosing `object`, and the
   companion of every enclosing class;
2. an import by name, also with an alias: `import limits.Limits.MAX`, `import limits.MAX`. An object, or a Java class,
   is imported from; a companion only by its own name, `import limits.Order.Companion.MAX`;
3. a top-level `const val` of the same package;
4. an import with `*` of a package, or of a Java class. Two with the name are ambiguous. An object cannot be imported
   with `*`.

In Java:

1. the record the annotation is in, with what it inherits from its interfaces; then every enclosing class, with what
   it inherits. A field of another class of the package needs the name of its class: `Limits.MAX`;
2. `import static limits.Limits.MAX;`;
3. `import static limits.Limits.*;`. Two with the name are ambiguous. An import without `static` brings no field.

An annotation on a class is not in its body: it sees neither its constants nor its nested classes, in both languages,
only those of the classes around it. A qualified name, `Limits.MAX`, names its class the way a class is found: nested
in the class or one around it, imported by name, of the same package, or imported with `*`; Kotlin finds a constant of
a companion through the name of its class, but not one a superclass declares. Java reads a constant of a Kotlin object
or companion by the name of its class, `Limits.MAX`, but not a top-level one through its file, `LimitsKt.MAX`.

The value of a constant is computed where it is declared, so a constant may name others through the imports of its
own file. A finding says why a name has no value:

```text
RIALTO-E003 Order.note: @Length(maxLength = MAX): MAX is not in scope, though the sources declare limits.OrderLimits.MAX
RIALTO-E003 Order.note: @Length(maxLength = MAX): MAX is ambiguous: limits.MAX and other.MAX
RIALTO-E003 Order.note: @Length(maxLength = MAX): STEP is not in scope, though the sources declare base.Units.STEP (in the value of limits.OrderLimits.MAX)
```

#### Values

Each value has the type its compiler gives it, and is computed as the JVM computes it, so the contract holds what the
compiled annotation holds:

- a number has the type it is written in. In Kotlin a whole number is an `Int`, or a `Long` with `L` or where no
  `Int` holds it, and a sign before it is part of it: `-2147483648` is an `Int`. In Java a whole number is an `int`,
  `2147483648` only after a `-`, and a `float` or `double` too large for its type, or so small it rounds to 0, is not
  read;
- arithmetic is in the larger type of its two values, at least `Int`, as the JVM does it: an `Int` overflows,
  `2147483647 + 1` is `-2147483648`, `7 / 2` is `3`, `0.1 + 0.2` is `0.30000000000000004` and `1.0 / 0` is
  `Infinity`;
- a value in a string is written as Kotlin and Java write it: `"${2f}"` and `"" + 2f` are `"2.0"`, `"" + 1e21` is
  `"1.0E21"`. Kotlin adds to a string on its left only, and Java on either side;
- in Kotlin `'A' + 1` is `'B'` and `'b' - 'a'` is `1`, and a `Char` is no number; in Java a `char` is one, so
  `'a' + 'b'` is `195`;
- a constant has the type it declares: Java converts its value to it, so `static final char C = 65` is `'A'` and
  `static final double D = 1` is `1.0`, and only a field of a primitive type or `String` is a constant (an `Integer`
  or an array is not). Kotlin takes an `Int` literal as a `Long`, `Short` or `Byte`;
- an argument of `Int` is an `Int` in Kotlin, and in Java an `int`, `short`, `byte` or `char`: `@Length(maxLength = 'A')`
  is 65 in Java, and `RIALTO-E003` in Kotlin.

What the compiler computes no value of has none, and is `RIALTO-E003` with the reason: a whole number divided by 0,
an operator its values do not have, such as `1 + "a"` in Kotlin, or a constant its type does not hold:

```text
RIALTO-E003 Order.note: @Length(maxLength = MAX): 1/0 divides by zero (in the value of limits.MAX)
RIALTO-E003 Order.note: @Length(maxLength = SHORT): limits.SHORT is declared byte, which does not hold the int 200
RIALTO-E003 Order.note: @Length(maxLength = BOXED): limits.BOXED is no constant: a constant is of a primitive type or String
```

#### The arguments an annotation has

The arguments must fit the declaration of the annotation in `rialto-annotations`, as Kotlin and Java check them.
Each of these is `RIALTO-E003`, with the declaration as its hint
(`It is declared as @Length(minLength = …, maxLength = …)`):

- an argument the annotation does not have: `@Length(maximum = 80)`, a second argument of `@Pattern`, or in Java
  `@Length(80)`, where `Length` has no argument `value`;
- an argument given twice, by position and by name: `@Length(1, minLength = 2)`;
- an argument without a default that is missing: `@Pattern` without `value`, `@Union` without `discriminator`;
- an annotation written twice on one declaration: none is repeatable;
- an empty string for an argument without a default, which has no value, such as `@Pattern("")` or `@Variant("")`,
  and an empty member of `@RequiredWhen` or `@AbsentWhen`. For an argument with a default, such as
  `@Entity(invariant = "")`, the empty string is that default.

### What is read

Every declaration of Kotlin reads: classes (also with any expression as a delegate, `: T by …`), interfaces, objects,
enum classes with their entries and bodies, `fun interface`, `typealias`, functions and
properties (also with an annotated receiver or one in parentheses, `fun ((Int) -> Unit).twice()`), the accessors,
delegates and explicit backing fields of properties, annotations with a use-site target (`@field:…`, `@file:…`),
context parameters, generics with their bounds and `where`, and types that are never null, `T & Any`. Bodies of
functions, initializers and accessors are read past, bracket by bracket. A class declared in one is never exported, so
an annotation of Rialto there is `RIALTO-E003`: declare the class at the top level or in the body of a class.

A line break means nothing inside brackets, in a type or before the name of a declaration, and an expression goes on at
the next line where Kotlin's grammar lets it: after an operator, `if (…)`, `else` or `in`, and before `.`, `?:`, `else`
or the `{` of a `when (…)`; a primary constructor, with its modifiers and annotations, may start at a later line. Two
kinds of line break are not read, and stop the export with `RIALTO-E005`: a line break after `>` as a comparison, which
the exporter cannot always tell from the close of type arguments, and a line break after the name of an infix function,
as after `"a" to`; the finding says so.

Every declaration of Java reads: classes, interfaces, enums with their constants and bodies, records with their
compact constructors, annotation interfaces, `sealed` and `non-sealed` types with `permits`, generics with their
bounds, type annotations (also after the type parameters of a method, `<T> @Nullable T first()`, and on array
dimensions, `int x @A []`), fields, methods and constructors, and the files `package-info.java` and
`module-info.java`, and every import: by name, with `*`, `static`, and `import module`. Bodies of methods,
constructors and initializers are read past, bracket by bracket, so a lambda or a `switch` with patterns in a body
never stops the export, and an annotation of Rialto in one is `RIALTO-E003` as in Kotlin; so is the value of a field that is no constant. Unicode escapes (`\u0041`) and text blocks
read as the compiler reads them.

Nothing else is read: no file but `.kt` and `.java` (no `.kts`), and no compiled class or jar, as the exporter has no
classpath. A class outside the sources is known by the qualified name its imports give it (see
[Properties](#properties)); of the modules a Java file imports, the exporter knows those of the JDK it runs on and
that of Rialto.

A file that does not read as its language is `RIALTO-E005`, at the line where it stops, with the declaration it is
in:

```text
RIALTO-E005 Shipment: ')' expected, but found ']'
```

Then the export writes no contract, because without every declaration it would report types as unknown that are only
unread. A file the compiler accepts reads; if one does not, it is a gap in the exporter, worth reporting.

## The base contract

The base is a contract like any other, in one file or several (K5). Its `info`, `sources`, `mappings` and every other
section are kept as they are written, in their order and with their extension keys at every depth
(`x-<generator>-<name>`, K1.8); the exported `types` and `shapes` are added to them, after those of the base. A
section the base lacks comes where a contract usually has it: `types` after `info`, `sources` and `auth`, and
`shapes` after `types`. A type or shape that the code exports and the base also declares is `RIALTO-E002`, as is one
that two classes export. Local source paths of the base are rewritten, so they stay correct from the directory of
the exported contract. A base over several files is written as one: its bundled form.

The remote sources of the base are pinned in the lock of the base (K4), next to it, and the lock of the exported
contract is a copy of that lock. The export completes the lock of the base before it writes anything: a source
without a pin is fetched and pinned, a pin that is there is kept, and a source that has changed since is
`RIALTO-S004` until `rialto sources update` or `rialtoSourcesUpdate` accepts it. Offline, a source that is not pinned
or not cached is `RIALTO-S003`. When a pin cannot be made, the export stops and leaves an earlier output and its
lock as they were.

Without a base, the exported contract has `info: {name: exported, version: 0.1.0}`.

## Types

| Annotation | On | Exports |
|---|---|---|
| `@Entity(aggregateRoot, invariant)` | data class, record | an `entity`; its identity is the property marked `@Identity`, or the properties for a composite identity (D2.2) |
| `@ValueObject(invariant, wraps)` | data class, record, value class, object | a `value`; a value class over one scalar, or a class with `wraps = true` over one scalar, is a wrapper (`wraps`), and an object carries no data |
| `@Enumeration(extensible)` | enum class or enum, sealed interface | an `enum` (see [Enums](#enums)) |
| `@Union(discriminator)` | sealed interface or class | a `union`; every direct subtype is a variant (see [Unions and variants](#unions-and-variants)) |
| `@Variant(value)` | variant of a union | its discriminator value; without it, the class name with a lower-case first letter: `cardPayment` for `CardPayment` |
| `@Projection(source)` | data class, record | a `projection` of `source`; `@Source("destination.city")` on a property gives its path |
| `@Shape(source, partial)` | data class, record | a shape of `source`, an exported type or a type of the base (D4) |

### The properties of a class

The properties of a class are the `val` and `var` parameters of its primary constructor, or in Java the components of a
record. A Kotlin class also has those of its superclasses:

```kotlin
abstract class Auditable(val createdAt: Instant)

@Entity
data class Order(@Identity val id: UUID, val note: String) : Auditable(Instant.now())  // createdAt, id, note
```

- The properties of the topmost superclass come first, and those of the class itself last.
- The annotations and the KDoc on a parameter of a superclass hold in every subclass, `@Identity` included. They are
  held against the class that inherits them: `@Identity` in the superclass of a value object is `RIALTO-E003`.
- A property that the subclass overrides in its constructor is one property, at the place it has in the superclass, and
  the declaration of the subclass goes, with its annotations and its KDoc.
- Every variant of a `@Union sealed class Payment(val amount: Int)` has the property `amount`.
- A parameter of a superclass without `val` or `var` is no property, and no mistake. In the exported class itself, a
  parameter without them may only pass a value on to an inherited property of its name, and has no annotation of Rialto.
- A superclass that is not in the sources, or that is named through a `typealias`, is `RIALTO-E003`: the export cannot
  tell its properties. Add its directory to the sources.
- A property whose type is a type parameter of the superclass, `Base<T>(val value: T)`, is `RIALTO-E001`.

**A property in the body of a class is never in the contract**, in the class itself or in a superclass, also when it has
a value of its own or a serializer writes it. Declare it in the primary constructor to export it.

- An annotated class without a primary constructor, or an annotated Java class that is no record, is `RIALTO-E003`
  ("needs a primary constructor", or in Java "needs to be a record"). An `object` has no properties.
- Any other Kotlin parameter without `val` or `var` is `RIALTO-E003`: it declares no property, and a serializer reads and
  writes properties only.
- A `vararg` is `RIALTO-E001`: it is an array, which has no contract type. Use a `List`.
- A class with values of its own is neither `abstract` nor `sealed`: an annotated class that is one of them is
  `RIALTO-E003`.
- An entity has an identity: `@Entity` without a property marked `@Identity` is `RIALTO-E003`.

A class exports one type or one shape: two of `@Entity`, `@ValueObject`, `@Projection`, `@Union`, `@Enumeration`
and `@Shape` on one class are `RIALTO-E003`. See [Where each annotation goes](#where-each-annotation-goes) for the annotations each
class and property takes. An `enum class` or Java `enum` that an exported type refers to is exported without an
annotation.

### Descriptions

The KDoc or Javadoc of a class is the `description` of its type or shape. The description of a property of an
entity or a value is the first of these that is there:

1. `@property name text` or `@param name text` in the documentation of the class, also written
   `@param[name] text`;
2. in Kotlin, the KDoc right before the parameter, or between its annotations and its name.

The exporter reads a Java documentation comment in Markdown too, `///` (JEP 467). A code block between fences,
` ``` ` or `~~~`, is kept as written, and a line in it that starts with `@` is no tag. In Javadoc, such a line inside
an inline tag, such as `<pre>{@code` up to its closing `}`, is no tag either, as the `javadoc` tool reads it. For the
same reason a `{@` in a code block opens an inline tag in a `/** */` comment, but not in a Markdown one.

### Unions and variants

A union is a sealed interface or a sealed class, as only a sealed type knows all its variants: `@Union` on any other
type is `RIALTO-E003`. Every direct subtype is a variant, and a union has at least two of them: one with fewer is
`RIALTO-E004`. Its variants are all entities or all values (D2.6): the validation of the exported contract reports
a union that mixes them.

A variant without `@Entity` or `@ValueObject` is exported as a value, so it has the form of one:

- it has a primary constructor, or in Java it is a record: a class without one, or a Java class that is no record,
  is `RIALTO-E003`. An `object`, or a record without components, is a variant without properties;
- it is neither `abstract` nor `sealed`: a `sealed class Voucher : Payment`, whose subclasses are the real
  variants, is `RIALTO-E003`. Let those subclasses implement `Payment` instead;
- it is no `enum class` and no `value class`: those are `RIALTO-E003` as well.

Two variants of a union with one discriminator value are `RIALTO-E003`.

### Names

The contract names a type or a shape by the simple name of its class. So two classes of one name that both export
one, such as `billing.Address` and `shipping.Address`, are `RIALTO-E002` at the second class, with the place of the
first. So are two enum classes of one name that a property refers to.

A property is named after its parameter or component, and a member of an enum after its constant, as they are
written. The export reads no annotation of a serializer: `@JsonProperty("a_b") val a` is the property `a`,
`@SerialName("open") OPEN` the member `OPEN`, and a property marked `@Transient` or `@JsonIgnore` is exported like any
other. Where the names on the wire differ from those in the code, write the names of the contract in the code, or
configure the serializer to write those.

### Wrappers

`@ValueObject(wraps = true)` makes a wrapper of a class with one property of a scalar type, in Kotlin and Java; with any
other properties it is `RIALTO-E003`. A Kotlin `value class` over one scalar is a wrapper without it. A value class
over anything else, such as `List<String>` or another wrapper, is `RIALTO-E003`: a serializer writes a value class
as the value it wraps, which the contract has only for a scalar.

A wrapper wraps a value that is never null: one over `String?`, or over `@Nullable String` in Java, is
`RIALTO-E001`. A property that may be absent holds the wrapper with a nullable type instead, such as
`val email: Email?`.

### Enums

An `enum class` or a Java `enum` is a closed enum; its members are the names of its entries. An extensible enum (K2.7) keeps a value it does not know, which an enum class
cannot hold. It is a sealed interface with a `data object` per member (a plain `object` is read too) and a
`data class Other` for the unknown value, all nested in its body:

```kotlin
@Enumeration(extensible = true)
sealed interface Speed {
    val wire: String

    data object Standard : Speed { override val wire = "standard" }
    data object Express : Speed { override val wire = "express" }
    data class Other(override val wire: String) : Speed
}
```

The members are the `wire` literals; a `data object` without `wire` is its name with a lower-case first letter, so
`SameDay` is `sameDay`. When the interface gives `wire` a value of its own, by a getter, each member needs a literal
`wire`: the export does not compute that value, so a member without one is `RIALTO-E003`. A closed enum may take this form too, without `Other`, such as for members that are no Kotlin
names. A member outside the body, a class in the body that does not implement the enum, a `wire` that is not a string
literal, an `Other` on an enum that is not extensible, or an extensible enum without `Other` is `RIALTO-E003`.

In Java, a member is a record without components, its wire value what its `wire()` returns, and `Other` a record
whose one component, `String wire`, implements `wire()`:

```java
@Enumeration(extensible = true)
public sealed interface Speed {
    String wire();

    record Standard() implements Speed {
        public String wire() { return "standard"; }
    }

    record Express() implements Speed {
        public String wire() { return "express"; }
    }

    record Other(String wire) implements Speed {}
}
```

A `wire()` that does anything but return a string literal is `RIALTO-E003`; a member without `wire()`, in an
interface that does not declare it, is its name with a lower-case first letter. Where the interface gives a `default`
`wire()`, a member without its own is `RIALTO-E003`.

## Properties

| Annotation | Contract |
|---|---|
| `@Identity` | the entity's `identity` |
| `@Owned`, `@Reference` | `relation: owned`, `relation: reference` |
| `@Length(minLength, maxLength)` | `minLength`, `maxLength`; `-1` is no bound |
| `@Range(minimum, maximum, exclusiveMinimum, exclusiveMaximum, multipleOf)` | `minimum`, `maximum` (inclusive), `exclusiveMinimum`, `exclusiveMaximum` and `multipleOf`; each argument is a number written as text, `"1"` or `"0.5"`, and an empty one is no bound |
| `@Items(minItems, maxItems, uniqueItems)` | `minItems`, `maxItems`, `uniqueItems`; `-1` is no bound |
| `@Pattern(value)` | `pattern` (ECMA-262) |
| `@Format(value)` | `format`, such as `email` |
| `@Decimal(precision, scale)` | the type `decimal(p,s)` of a `BigDecimal`, also as the `wraps` of a wrapper: a value class, or a class with `@ValueObject(wraps = true)` |
| `@Default(value, phase)` | `default`; `value` is JSON text, such as `"\"standard\""` or `"3"`, and not blank; a number keeps the digits it is written with, an empty `[]` or `{}` is a default too, and an object that has a key twice is `RIALTO-E003`; and `phase` is `Phase.DECODE`, `Phase.BUSINESS` or `Phase.STORAGE` |
| `@RequiredWhen(property, members…)` | `requiredWhen` (D3.6) |
| `@AbsentWhen(property, members…)` | `absentWhen` (D3.6) |
| `@MinimumOf(value)`, `@MaximumOf(value)` | `minimumOf`, `maximumOf` (D3.7) |
| `@Role(value, provider)` | the role of a shape property, a `RoleKind`: `CALLER`, `APPLICATION` with its provider, `STORAGE` or `DERIVED` (D4); a property without `@Role` has the role `CALLER`, and only `APPLICATION` has a provider |

Three of these have a rule of their own:

- `@Decimal` takes a precision of 1 to 38 and a scale of 0 to the precision; any other is `RIALTO-E003`.
- `@Owned` and `@Reference` exclude each other: both on one property are `RIALTO-E003`.
- `@Role` has a `provider` for `APPLICATION` only: a `provider` on any other role is `RIALTO-E003`, as is
  `APPLICATION` without one.

### Nullable types and collections

A nullable Kotlin type is `nullable: true`, and a nullable element or map value keeps its `?`: `List<String?>` is
`list<string?>` and `Map<String, Int?>` is `map<string, int32?>`.

As in K2.12, collections do not nest, and a map key is never nullable and is a `string`, `uuid`, `int32`, `int64`
or `date`, or an enum, also one of the base. So a `List<List<String>>`, a `Map<String, List<String>>` or a
`Map<Boolean, Int>` is `RIALTO-E001`, with a hint that says which rule it breaks. A JSON object,
`Map<String, Any?>`, is `json` and no collection, so a `List<Map<String, Any?>>` is `list<json>`.

A Java type is never null, unless an annotation named `Nullable` says so: that of JSpecify, Jakarta, JetBrains,
Spring or any other, on the component (`@Nullable String note`) or on its type (`List<@Nullable String>` is
`list<string?>`). `Optional` has no contract type: a value that may be absent is `@Nullable`. A primitive cannot be
null, so `@Nullable int` is `RIALTO-E001`: write `@Nullable Integer`. An inner class of a generic class, such as
`Holder<String>.Item`, needs an instance of its outer class and has no contract type either.

### Shapes and projections

The source of `@Shape` and `@Projection` is a class annotated as a type, a variant of a union, or a type of the base;
any other, or projections whose sources go round in a circle, is `RIALTO-E004`. The contract gives a property of a
shape or projection the type of its source, so the type its class declares is held against it, also against a type
of the base:

- a shape property is a property of its source: one its source does not have is `RIALTO-E003`;
- a projection property is the property its path ends at (its name, or `@Source("destination.city")`): a path that ends
  at none is `RIALTO-E003`;
- the type is that of the source, as a contract type, `List<String>` for `list<string>`; another is `RIALTO-E003`. A
  `BigDecimal` takes the precision and scale of its source, so it carries no `@Decimal` of its own;
- a projection property is nullable exactly when a property on its path is, `destination.city` through a nullable
  `destination` included; a shape property may be nullable only where its source property is, or in a partial shape
  (`partial = true`). Either difference is `RIALTO-E003`.

### The class a type names

A type is the class its name stands for where it is written, found as the compiler of its language finds it. A class
of the sources goes first, in this order:

1. nested in the class or in a class around it, or in Kotlin in the companion of either;
2. imported by its name, also with an alias;
3. in the same package;
4. imported with `*`. A built-in class of Kotlin, such as `String`, `List` or `Enum`, goes before a class imported
   with `*`, and in Java a class of `java.lang` makes a class of its name imported with `*` ambiguous, which `javac`
   refuses.

A class that the name cannot see is passed over, such as a `private` class of another file or of a superclass, or a Java
class of another package without `public`.

A class of the package without a name is found from that package, or through an import by its name, which only
Kotlin has; another package does not see it.

In a qualified name, `Outer.Inner`, each part after the first is a class nested in the one before it. In Java that
is also a class it inherits: `Sub.Nested` finds `Nested` in a superclass or an interface of `Sub`, as `javac` does.
Kotlin finds only a class nested in `Outer` itself, so there `Sub.Nested` is `RIALTO-E001`.

What the class is decides the contract type:

- A class of the sources that exports a type is that type.
- A class of the sources that exports no type is `RIALTO-E001`, with a hint to annotate it, also when another class
  of its simple name is exported: `shipping.Address` is never `billing.Address`.
- A class outside the sources is a scalar or a collection of the table below, and only by its qualified name. An
  import gives it that name: an import by name, an import with `*`, or one that its language makes by default
  (`kotlin.*`, `kotlin.collections.*` and the other default imports of Kotlin, `java.lang.*` in Java). So the table
  holds `java.time.Duration`, and not a class `shop.Duration` of the sources, nor `kotlin.time.Duration`.
- Any other class outside the sources may be a type of the base, by its simple name.

A supertype and a class literal are found the same way: a variant of a union, and a member of an enum in the sealed
form, is a class whose supertypes name that class, and a class literal (`source = Order::class`) names the class it
stands for there.

### Type parameters and type aliases

A type parameter and a Kotlin `typealias` are no type of the contract: the export reads neither the type an alias
stands for nor a class once for each type it holds. A property of such a type is `RIALTO-E001`, with a hint that
names what the name is.

Each also hides a class of its name where the compiler finds it first. So the `String` in
`data class Box<String>(val text: String)`, and a `String` beside `typealias String = Int`, are `RIALTO-E001` too.

- **A type parameter.** Kotlin finds a type parameter of a class before every class of its name, and those of the
  classes around an `inner` class too; a class that is not `inner` does not know them. Java finds one after a class
  its own class declares and before one that class inherits.
- **A type alias.** An alias is found where a class of its place would be: nested in the class or one around it,
  inherited, in the companion, imported by its name, in the same package, or imported with `*`. An alias of the
  package goes before a class imported with `*` or by default, and an import by name goes before that alias. A
  `private` alias is known in its own file only.

An alias is no annotation of Rialto, no `source` of a shape or projection and no type of a constant either, whatever
it stands for.

### Kotlin and Java types

The table names each type without its package. `String`, `Int`, `List` and the other types of Kotlin are of
`kotlin` or `kotlin.collections`, and those of Java of `java.lang` or `java.util`. For both languages, `BigDecimal`
is of `java.math`, `URI` and `URL` of `java.net`, `UUID` of `java.util`, the types from `LocalDate` to `Period` of
`java.time`, and `JsonNode` of Jackson: `tools.jackson.databind` or `com.fasterxml.jackson.databind`.

| Kotlin | Java | Contract |
|---|---|---|
| `String`, `URI`, `URL` | `String`, `URI`, `URL` | `string` |
| `Int`, `Short` | `int`, `Integer`, `short`, `Short` | `int32` |
| `Long` | `long`, `Long` | `int64` |
| `Double`, `Float` | `double`, `Double`, `float`, `Float` | `float64` |
| `BigDecimal` | `BigDecimal` | `decimal`, or `decimal(p,s)` with `@Decimal` |
| `Boolean` | `boolean`, `Boolean` | `boolean` |
| `UUID` | `UUID` | `uuid` |
| `LocalDate`, `LocalTime`, `LocalDateTime` | the same | `date`, `localTime`, `localDateTime` |
| `Instant`, `OffsetDateTime`, `ZonedDateTime` | the same | `instant`, `offsetDateTime`, `zonedDateTime` |
| `Duration`, `Period` | the same | `duration`, `period` |
| `ByteArray` | `byte[]` | `bytes` |
| `JsonNode`, `Any`, `Map<String, Any?>` | `JsonNode`, `Object`, `Map<String, @Nullable Object>` | `json` (K2.10) |
| `List`, `MutableList`, `Collection`, `Iterable` | `List`, `Collection`, `Iterable` | `list<T>` |
| `Set`, `MutableSet` | `Set` | `set<T>` |
| `Map`, `MutableMap` | `Map` | `map<K, V>` |
| an exported class or enum | an exported record or enum | its name |

## Where each annotation goes

Kotlin and Java keep an annotation of a class on a class, and one of a property on a parameter. The contract asks
more: each place takes the annotations below, and an annotation of Rialto on a place that does not take it is
`RIALTO-E003`, as the contract has nothing to hold it. A class with an annotation it does not take exports nothing.
The export reads the parameters of a primary constructor and the components of a record, and nothing else: an
annotation on a parameter of a function or of another constructor is not read, and not reported either.

| Place | Takes |
|---|---|
| a class | `@Entity`, `@ValueObject`, `@Projection`, `@Union`, `@Enumeration`, `@Shape` |
| an enum class or a Java enum | `@Enumeration` |
| a variant of a union | `@Entity`, `@ValueObject`, `@Variant` |
| a member of an enum in the sealed form | none |
| a property of an entity | `@Identity`, `@Owned`, `@Reference`, `@Length`, `@Range`, `@Items`, `@Pattern`, `@Format`, `@Decimal`, `@Default`, `@RequiredWhen`, `@AbsentWhen`, `@MinimumOf`, `@MaximumOf` |
| a property of a value | `@Reference`, `@Length`, `@Range`, `@Items`, `@Pattern`, `@Format`, `@Decimal`, `@Default`, `@RequiredWhen`, `@AbsentWhen`, `@MinimumOf`, `@MaximumOf` |
| the property of a wrapper | `@Decimal` |
| a property of a shape | `@Role`, `@Length`, `@Range`, `@Items`, `@Pattern`, `@Format` |
| a property of a projection | `@Source` |
| a parameter of another class | none |

A class takes one of its annotations: see [Types](#types). A wrapper has no properties of its own in the contract, so
a constraint on its value has nowhere to go; only `@Decimal` gives the precision and scale of the `BigDecimal` it
wraps. `@Decimal` is for a `BigDecimal` of its own, nullable or not: on any other type, such as a `String` or a
`List<BigDecimal>`, it is `RIALTO-E003`. Another class is one whose parameters the
export does not read as properties, such as a class without an annotation of Rialto, or an enum class with
parameters of its own.

## The type index

The contract names types, not classes. A generator that writes JVM code against the authored classes, such as mappers
that build them, reads their names from the type index that the export writes next to the contract: `contract.jvm.json`
for `contract.rialto.yaml`. It is not part of the contract, and a contract that is not exported has none.

The index holds every type and shape that the annotations export, in the order of the contract, with the qualified
name of its class, including the classes it is nested in. An enum also has the form of its members and, per member as
the contract writes it, the name of its constant, data object or record. An extensible enum names its holder of an
unknown value under `other`. A type or shape of the base has no class, so it is not in the index.

```json
{
  "types" : {
    "Shipment" : {
      "class" : "example.Shipment"
    },
    "Size" : {
      "class" : "example.Size",
      "enum" : "constants",
      "members" : {
        "small" : "small"
      }
    },
    "Priority" : {
      "class" : "example.Priority",
      "enum" : "objects",
      "members" : {
        "standard" : "Standard",
        "same-day" : "SameDay"
      },
      "other" : "Other"
    }
  },
  "shapes" : {
    "CreateShipment" : {
      "class" : "example.CreateShipment"
    }
  }
}
```

| `enum` | Declared as | A member is |
|---|---|---|
| `constants` | A Kotlin `enum class` or a Java `enum` | Its constant: `Size.small` |
| `objects` | A Kotlin sealed interface of `data object`s | Its object: `Priority.Standard` |
| `records` | A Java sealed interface of records | A new record: `new Priority.Standard()` |

`ContractExporter.typeIndexOf(output)` returns where the index of `output` is written.

## Diagnostics

The export reports its own findings with the area `E`, `RIALTO-E001` to `RIALTO-E005`: a property type without a
contract type, a name that is exported twice, a mistake in an annotation, a class that an annotation names and that
is not exported, and a source that cannot be read. [diagnostics.md](diagnostics.md) lists what each code
reports. A finding about a property is at the line of its name, and one about a class at the line of the class.

After writing, the exported contract is validated, so a mapping in the base that does not fit the exported types is
reported as in a contract written by hand.
