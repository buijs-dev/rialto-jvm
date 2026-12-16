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

package dev.buijs.rialto.export

import dev.buijs.rialto.core.diagnostics.Code
import dev.buijs.rialto.core.diagnostics.Diagnostics
import dev.buijs.rialto.core.diagnostics.Location
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.Shape
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.export.jvmsource.DocComment
import dev.buijs.rialto.export.jvmsource.Parameter
import dev.buijs.rialto.export.jvmsource.SourceFile
import dev.buijs.rialto.export.jvmsource.TypeRef

/**
 * Scans annotated Kotlin and Java classes into the sections of the domain profile: [types] and [shapes].
 *
 * Each mistake in the annotations is a finding in [diagnostics], at the class or property it is about, in the words of
 * its language. Call [run] once.
 *
 * @param baseTypes the types of the base contract, which a property or a shape may name as well
 */
internal class ExportScan(
    files: List<SourceFile>,
    private val baseTypes: Map<String, TypeDecl>,
    private val diagnostics: Diagnostics,
) {
    val types = linkedMapOf<String, TypeDecl>()
    val shapes = linkedMapOf<String, Shape>()

    /** The class of each exported type and shape, for the type index. */
    val typeClasses = linkedMapOf<String, IndexedClass>()
    val shapeClasses = linkedMapOf<String, IndexedClass>()

    /** The exported shapes and projections, with the types their classes declare, to hold against their sources. */
    val derived = mutableListOf<Derived>()

    private val located = Classes(files)
    private val constants = Constants(files, located)

    private val resolver = RialtoAnnotations(located)

    /** Every class, object, interface and record, annotated or not, as variants and enums need no annotation. */
    private val declarations = located.all.map { Declared(it, resolver) }

    private val classes = declarations.filter { it.annotations.isNotEmpty() }
    private val byLocation = declarations.associateBy { it.located }

    /** The classes that directly implement or extend each class, as their declarations name it. */
    private val subtypes =
        declarations
            .flatMap { declared -> located.supertypes(declared.located).map { it to declared } }
            .groupBy({ it.first }, { it.second })

    /** The classes annotated as a type; with the variants of the unions below, these are what a property may name. */
    private val exported = classes.filter { it.annotations.keys.any(TYPES::contains) }.map { it.located }.toSet()
    private val variants =
        classes
            .filter { it.annotation(AnnotationNames.UNION) != null }
            .flatMap { subtypes[it.located].orEmpty() }
            .map { it.located }
            .toSet()

    /** The classes that implement an enum in the sealed form: its members, holder, and any misplaced ones. */
    private val members =
        classes
            .filter { it.annotation(AnnotationNames.ENUMERATION) != null }
            .flatMap { subtypes[it.located].orEmpty() }
            .map { it.located }
            .toSet()

    /** The classes whose annotations do not fit their place, which export nothing. */
    private val refused = mutableSetOf<Declared>()

    /** The classes whose parameters are checked against their place, each once. */
    private val checked = mutableSetOf<Declared>()

    /**
     * The class that exports each type, and each shape, by its name.
     *
     * The first class of a name owns it; a second is reported, once, in [conflicting], and exports nothing.
     */
    private val typeOwners = mutableMapOf<String, Declared>()
    private val shapeOwners = mutableMapOf<String, Declared>()
    private val conflicting = mutableSetOf<Declared>()

    private val reader =
        PropertyReader(
            constants = constants,
            diagnostics = diagnostics,
            meet = ::meet,
        )

    /** Returns where the class that exports the type [name] is declared. */
    fun typeLocation(name: String): Location = typeOwners.getValue(name).location

    /** Returns where the class that exports the shape [name] is declared. */
    fun shapeLocation(name: String): Location = shapeOwners.getValue(name).location

    fun run() {
        declarations.forEach(::signatures)
        // Every class is placed before any is exported, so the order of the sources does not matter.
        val placed = classes.filter(::fits)
        placed.forEach(::type)
        placed.forEach { declared -> declared.annotation(AnnotationNames.SHAPE)?.let { shape(declared, it) } }
        declarations.filterNot(checked::contains).forEach { parameters(it, Place.PARAMETER) }
    }

    /**
     * Checks each annotation of Rialto on [declared] and its parameters against its declaration, as Kotlin and Java do.
     *
     * Every argument must be for a parameter, each parameter given at most once, every parameter without a default
     * given, and the annotation itself written once, as none is repeatable. Annotations that may be Rialto's but cannot
     * be told apart are reported as well, see [hidden].
     */
    private fun signatures(declared: Declared) {
        hidden(declared)
        declared.written.forEach { (parameter, annotations) ->
            val subject = subject(declared, parameter)
            annotations
                .groupBy { it.name }
                .filterValues { it.size > 1 }
                .keys
                .forEach {
                    invalid(
                        declared = declared,
                        message = "$subject: @$it is written twice, but it is not repeatable",
                        parameter = parameter,
                    )
                }

            annotations.forEach { annotation ->
                annotation.mistakes().forEach {
                    invalid(
                        declared = declared,
                        message = "$subject: $it",
                        hint = "It is declared as ${annotation.signature.declaration}",
                        parameter = parameter,
                    )
                }
            }
        }
    }

    /**
     * Reports each annotation on [declared] or its parameters that may be Rialto's but cannot be told apart.
     *
     * That is a name that a wildcard or module import of Rialto brings, but that a class of another import with `*`
     * makes ambiguous, or, beside `import module`, another import or module that may bring a class of the name, see
     * [RialtoAnnotations.hidden]. No name of Rialto is one that Kotlin or Java imports by default (docs/annotations.md
     * of rialto-spec, rule 5).
     */
    private fun hidden(declared: Declared) {
        val onClass = Triple(null, declared.outside, declared.declaration.annotations)
        val onParameters =
            declared.declaration.constructor
                .orEmpty()
                .map { Triple(it.name, declared.inside, it.annotations) }
        (listOf(onClass) + onParameters).forEach { (parameter, scope, annotations) ->
            resolver.hidden(scope, annotations).forEach { (name, found) ->
                invalid(
                    declared = declared,
                    message = "${subject(declared, parameter)}: @$name is $found",
                    hint = "Import dev.buijs.rialto.annotations.$name by its name",
                    parameter = parameter,
                )
            }
        }
    }

    /**
     * Whether the annotations on the class [declared] fit its [place].
     *
     * A class exports one type or one shape at most, and has only the annotations its place takes
     * (docs/annotations.md). A class that does not fit is reported, and exports nothing; its parameters are not checked
     * further.
     */
    private fun fits(declared: Declared): Boolean {
        val kinds = EXPORTS.filter { declared.annotation(it) != null }
        if (kinds.size > 1) {
            val annotations = kinds.joinToString(" and ") { "@$it" }
            invalid(
                declared = declared,
                message = "${declared.name}: $annotations exclude each other: a class exports one type or shape",
            )
        }

        val place = place(declared)
        val misplaced = declared.annotations.keys.filterNot(place.annotations::contains)
        misplaced.forEach {
            invalid(
                declared = declared,
                message = "${declared.name}: @$it does not go on ${place.title}",
                hint = place.takes,
            )
        }

        val fits = kinds.size < 2 && misplaced.isEmpty()
        if (!fits) {
            refused += declared
            checked += declared
        }

        return fits
    }

    /** Returns the place of [declared], which tells the annotations it may have. */
    private fun place(declared: Declared): Place =
        when {
            declared.located in variants -> Place.VARIANT
            declared.located in members -> Place.MEMBER
            isEnumClass(declared) -> Place.ENUM_CLASS
            else -> Place.CLASS
        }

    /**
     * Reports each annotation of Rialto on a parameter of [declared] that [place] does not take; once per class.
     *
     * `@Decimal` on a parameter whose type is no `BigDecimal` is reported too, as it gives the precision and scale of a
     * decimal number.
     */
    private fun parameters(
        declared: Declared,
        place: Place,
    ) {
        if (!checked.add(declared)) {
            return
        }

        declared.parameters.forEach { (param, annotations) ->
            val subject = "${declared.name}.${param.name}"
            annotations.keys.filterNot(place.annotations::contains).forEach {
                invalid(
                    declared = declared,
                    message = "$subject: @$it does not go on ${place.title}",
                    hint = place.takes,
                    parameter = param.name,
                )
            }

            val decimal = AnnotationNames.DECIMAL in annotations && AnnotationNames.DECIMAL in place.annotations
            if (decimal && meet(param.type, declared.inside) != Met.Outside(BIG_DECIMAL)) {
                invalid(
                    declared = declared,
                    message = "$subject: @Decimal is for a BigDecimal, not for '${param.type}'",
                    hint = "Declare it as a BigDecimal, or take @Decimal off",
                    parameter = param.name,
                )
            }
        }
    }

    /** Exports the type that [declared] declares by the one annotation of [TYPES] on it, if any. */
    private fun type(declared: Declared) {
        val annotation = TYPES.mapNotNull(declared::annotation).singleOrNull() ?: return
        if (annotation.name in CONSTRUCTED) {
            onlyProperties(declared)
        }

        when (annotation.name) {
            AnnotationNames.ENTITY -> entity(declared, annotation)
            AnnotationNames.VALUE_OBJECT -> value(declared, annotation)
            AnnotationNames.PROJECTION -> projection(declared, annotation)
            AnnotationNames.UNION -> union(declared, annotation)
            // The one of TYPES that is left: `@Enumeration`.
            else -> annotatedEnum(declared, annotation)
        }
    }

    /**
     * Exports [type] under the name of [declared], and returns whether it did.
     *
     * A class with the name of a type that another class exports is reported (`RIALTO-E002`), as the contract names a
     * type by its simple name.
     */
    private fun export(
        declared: Declared,
        type: TypeDecl,
        indexed: IndexedClass = IndexedClass(declared.located.qualified),
    ): Boolean {
        val owns = owns(typeOwners, declared, "a type")
        if (owns) {
            types[declared.name] = type
            typeClasses[declared.name] = indexed
        }

        return owns
    }

    /** Exports [shape] under the name of [declared], and returns whether it did, as [export] does for a type. */
    private fun exportShape(
        declared: Declared,
        shape: Shape,
    ): Boolean {
        val owns = owns(shapeOwners, declared, "a shape")
        if (owns) {
            shapes[declared.name] = shape
            shapeClasses[declared.name] = IndexedClass(declared.located.qualified)
        }

        return owns
    }

    /**
     * Whether [declared] owns its name among [owners], being the first class of that name.
     *
     * A later class of the name is reported once, as `RIALTO-E002`.
     */
    private fun owns(
        owners: MutableMap<String, Declared>,
        declared: Declared,
        what: String,
    ): Boolean {
        val owner = owners.getOrPut(declared.name) { declared }
        if (owner !== declared && conflicting.add(declared)) {
            diagnostics.error(
                code = Code.EXPORT_CONFLICT,
                message = "'${declared.name}' is exported as $what by two classes, here and at ${owner.location}",
                location = declared.location,
                hint = "The contract names $what by its simple name: rename one of them",
            )
        }

        return owner === declared
    }

    /**
     * Returns what [type], the type of a property written in [scope], stands for; meeting an enum class exports it.
     *
     * The name finds a class of the sources as the compiler does, else a type of the base by its simple name, else a
     * class outside the sources by its qualified name. A property may name an enum class, a class annotated as a type,
     * a variant of a union, or a type of the base.
     *
     * An enum class needs no annotation: the first property that meets it exports it, so this is no mere question. That
     * it is exported also when the class of the property turns out to be wrong does no harm, as any finding stops the
     * export. An enum class is checked first, since one with an annotation of Rialto is an annotated class too.
     */
    private fun meet(
        type: TypeRef,
        scope: Scope,
    ): Met {
        val path = type.name.split('.')
        val found =
            when (val named = located.named(path, scope)) {
                is Found.Class -> byLocation.getValue(named.located)
                is Found.Alias -> return Met.Alias(path.last())
                is Found.TypeParameter -> return Met.TypeParameter(named.name)
                null -> return outside(path, scope)
            }

        if (isEnumClass(found)) {
            export(declared = found, type = enumClass(found), indexed = enumClassIndexed(found))
            return Met.Known(name = found.name, enum = true)
        }

        return if (isType(found.located)) {
            Met.Known(name = found.name, enum = found.annotation(AnnotationNames.ENUMERATION) != null)
        } else {
            Met.Unexported(name = found.name, shape = found.annotation(AnnotationNames.SHAPE) != null)
        }
    }

    /** Whether [found] is a type of the contract: a class annotated as one, or a variant of a union. */
    private fun isType(found: Located): Boolean = found in exported || found in variants

    /**
     * Returns what [path] names in [scope] when it is no class of the sources.
     *
     * That is a type of the base by its simple name, unless the qualified name is a type the dialect knows; otherwise
     * the class outside the sources by its qualified name.
     */
    private fun outside(
        path: List<String>,
        scope: Scope,
    ): Met {
        val qualified = located.outside(path, scope)
        val simpleName = qualified.substringAfterLast('.')
        val base = qualified !in scope.dialect.known && simpleName in baseTypes
        return if (base) {
            Met.Known(name = simpleName, enum = baseTypes[simpleName] is TypeDecl.Enum)
        } else {
            Met.Outside(qualified)
        }
    }

    /**
     * Returns the simple name of the type that the class literal `source` of [usage] on [declared] names.
     *
     * That is a class of the sources annotated as a type or a variant, or another class that is a type of the base. Any
     * other is reported as `RIALTO-E004` and gives null.
     */
    private fun source(
        declared: Declared,
        usage: RialtoAnnotation,
    ): String? {
        val path = arguments(declared).classLiteral(usage, "source") ?: return null
        val named = located.named(path, declared.outside)
        val found = (named as? Found.Class)?.located
        val source = found?.declaration?.name ?: path.last()
        // A type alias is no type of the base, whatever its name.
        val known = if (found == null) named == null && source in baseTypes else isType(found)
        if (!known) {
            val named = found?.qualified ?: path.joinToString(".")
            diagnostics.error(
                code = Code.UNKNOWN_CLASS,
                message =
                    "@${usage.name} on ${declared.name}: '$named' is not an exported type or a type of the base",
                location = declared.location,
            )
        }

        return source.takeIf { known }
    }

    private fun entity(
        declared: Declared,
        usage: RialtoAnnotation,
    ) {
        parameters(declared, Place.ENTITY_PROPERTY)
        if (!constructed(declared, usage)) {
            return
        }

        val identity = declared.parameters.filter { AnnotationNames.IDENTITY in it.second }.map { it.first.name }
        if (identity.isEmpty()) {
            invalid(
                declared = declared,
                message = "@Entity on ${declared.name} needs a property with @Identity, as an entity has an identity",
                hint = "Mark the property that identifies it with @Identity, or each property of a composite identity",
            )
            return
        }

        val arguments = arguments(declared)
        export(
            declared = declared,
            type =
                TypeDecl.Entity(
                    identity = identity,
                    aggregateRoot = arguments.flag(usage, "aggregateRoot"),
                    invariant = arguments.text(usage, "invariant"),
                    properties = properties(declared),
                    description = declared.description,
                ),
        )
    }

    /**
     * Exports the value object [declared], as a wrapper or with properties.
     *
     * A `value class`, or a class with `@ValueObject(wraps = true)`, of one scalar property becomes a wrapper
     * (`wraps`), `decimal(p,s)` with `@Decimal`; any other class has properties. A wrapper of anything but one scalar
     * is reported: a serializer writes a value class as the value it wraps, which the contract only has for a scalar.
     */
    private fun value(
        declared: Declared,
        usage: RialtoAnnotation,
    ) {
        val arguments = arguments(declared)
        val invariant = arguments.text(usage, "invariant")
        val asked = arguments.flag(usage, "wraps")
        val wrapped = declared.parameters.singleOrNull()?.takeIf { asked || isValueClass(declared) }
        val wraps = wrapped?.let { (param, annotations) -> reader.wraps(declared, param, annotations) }
        parameters(declared, if (wrapped == null) Place.VALUE_PROPERTY else Place.WRAPPED)
        // A wrapper too has values of its own: an abstract or sealed class has only those of its subtypes.
        if (!constructed(declared, usage)) {
            return
        }

        if (wraps != null) {
            export(
                declared = declared,
                type = TypeDecl.Value(wraps = wraps, invariant = invariant, description = declared.description),
            )
            return
        }

        if (asked) {
            invalid(
                declared = declared,
                message = "@ValueObject(wraps = true) on ${declared.name} needs exactly one property, of a scalar",
            )
            return
        }

        if (wrapped != null) {
            invalid(
                declared = declared,
                message = "value class ${declared.name} wraps '${wrapped.first.type}', which is no scalar",
                hint = "A value class wraps one scalar; declare a data class to hold it as a property",
            )
            return
        }

        export(
            declared = declared,
            type =
                TypeDecl.Value(
                    invariant = invariant,
                    properties = properties(declared),
                    description = declared.description,
                ),
        )
    }

    /**
     * Exports the projection `@Projection(source = X::class)` on [declared].
     *
     * Its source is an exported type or a type of the base; each property takes the path of its `@Source`, or else its
     * own name.
     */
    private fun projection(
        declared: Declared,
        usage: RialtoAnnotation,
    ) {
        parameters(declared, Place.PROJECTION_PROPERTY)
        val source = source(declared, usage) ?: return
        if (!constructed(declared, usage)) {
            return
        }

        val exported =
            export(
                declared = declared,
                type =
                    TypeDecl.Projection(
                        source = source,
                        paths =
                            declared.parameters.associate { (param, annotations) ->
                                val source =
                                    annotations[AnnotationNames.SOURCE]?.let {
                                        arguments(declared, param.name).text(it, AnnotationNames.VALUE)
                                    }

                                param.name to (source ?: param.name)
                            },
                        description = declared.description,
                    ),
            )

        if (exported) {
            derive(declared, Derived.Kind.PROJECTION)
        }
    }

    /** Keeps the types that the shape or projection [declared] gives its properties, to hold against its source. */
    private fun derive(
        declared: Declared,
        kind: Derived.Kind,
        partial: Boolean = false,
    ) {
        derived +=
            Derived(
                name = declared.name,
                location = declared.location,
                kind = kind,
                partial = partial,
                properties =
                    declared.parameters.map { (param, annotations) ->
                        Derived.Typed(
                            name = param.name,
                            type = reader.typeOf(declared, param, annotations),
                            nullable = param.type.nullable,
                            location = declared.location(param.name),
                        )
                    },
            )
    }

    /**
     * Exports [declared] as a union of the direct subtypes of a sealed type.
     *
     * A subtype without `@Entity` or `@ValueObject` is exported as a value. Only a sealed type knows all its subtypes,
     * so a union of any other type is reported. Fewer than two variants is `RIALTO-E004`; two variants with the same
     * discriminator value are reported, and the union is then not exported.
     */
    private fun union(
        declared: Declared,
        usage: RialtoAnnotation,
    ) {
        if ("sealed" !in declared.declaration.modifiers) {
            invalid(
                declared = declared,
                message = "@Union on ${declared.name} needs a sealed interface or a sealed class",
            )
            return
        }

        val discriminator = arguments(declared).text(usage, "discriminator") ?: return
        val variants = subtypes[declared.located].orEmpty()
        if (variants.size < 2) {
            diagnostics.error(
                code = Code.UNKNOWN_CLASS,
                message = "Union ${declared.name} needs at least two subtypes",
                location = declared.location,
            )
            return
        }

        variants.forEach { variant(declared, it) }
        val values = variants.map { discriminatorValue(it) to it.name }
        val same = values.groupBy({ it.first }, { it.second }).filterValues { it.size > 1 }
        same.forEach { (value, names) ->
            invalid(
                declared = declared,
                message = "${declared.name}: ${names.joinToString(" and ")} have the same discriminator value '$value'",
            )
        }

        if (same.isEmpty()) {
            export(
                declared = declared,
                type =
                    TypeDecl.Union(
                        discriminator = discriminator,
                        variants = values.toMap(),
                        description = declared.description,
                    ),
            )
        }
    }

    /** Returns the discriminator value of [variant]: its `@Variant`, else its name with a lower-case first letter. */
    private fun discriminatorValue(variant: Declared): String =
        variant.annotation(AnnotationNames.VARIANT)?.let { arguments(variant).text(it, AnnotationNames.VALUE) }
            ?: variant.name.lowerFirst()

    /**
     * Exports a variant of [union] without `@Entity` or `@ValueObject` as a value.
     *
     * Such a variant needs a form to read properties from, even none: a primary constructor or a record. It may be
     * neither abstract nor sealed, nor an enum class. A variant that does not fit its place has been reported already.
     */
    private fun variant(
        union: Declared,
        variant: Declared,
    ) {
        val annotations = variant.annotations
        val exported = AnnotationNames.ENTITY in annotations || AnnotationNames.VALUE_OBJECT in annotations
        if (exported || variant in refused) {
            return
        }

        val modifier = abstraction(variant)
        if (modifier != null) {
            invalid(
                declared = variant,
                message = "${variant.name}, a variant of ${union.name}, is $modifier: a variant has values of its own",
                hint = "Let the subtypes of ${variant.name} implement ${union.name} instead",
            )
            return
        }

        if (isEnumClass(variant)) {
            invalid(
                declared = variant,
                message =
                    "${variant.name}, a variant of ${union.name}, is an enum class: a variant is an entity or a value",
            )
            return
        }

        parameters(variant, Place.VALUE_PROPERTY)

        if (variant.lacksConstructor) {
            invalid(
                declared = variant,
                message = "${variant.name}, a variant of ${union.name}, needs ${variant.dialect.properties}",
            )
        } else {
            onlyProperties(variant)
            export(
                declared = variant,
                type = TypeDecl.Value(properties = properties(variant), description = variant.description),
            )
        }
    }

    /**
     * Exports `@Enumeration` on an `enum class`, a Java `enum` or the sealed form.
     *
     * An extensible enum class cannot hold an unknown value (K2.7), so it is refused; only the sealed form may be
     * extensible.
     */
    private fun annotatedEnum(
        declared: Declared,
        usage: RialtoAnnotation,
    ) {
        val name = declared.name
        val dialect = declared.dialect
        val extensible = arguments(declared).flag(usage, "extensible")
        when {
            declared.isSealedInterface() -> {
                sealedEnum(declared, extensible)
            }
            !isEnumClass(declared) -> {
                invalid(declared = declared, message = "@Enumeration on $name needs ${dialect.enumForms}")
            }
            extensible -> {
                invalid(
                    declared = declared,
                    message =
                        "@Enumeration(extensible = true) on ${dialect.enumClass} $name: " +
                            "an ${dialect.enumClass} cannot hold an unknown value",
                    hint =
                        "Declare a sealed interface with a ${dialect.member} per member and " +
                            dialect.implementing(dialect.other, name),
                )
            }
            else -> {
                export(declared = declared, type = enumClass(declared), indexed = enumClassIndexed(declared))
            }
        }
    }

    /** Whether [declared] is an `enum class`, or a Java `enum`. */
    private fun isEnumClass(declared: Declared): Boolean = "enum" in declared.declaration.modifiers

    private fun enumClass(declared: Declared): TypeDecl.Enum =
        TypeDecl.Enum(members = declared.declaration.entries, description = declared.description)

    /** The class of the `enum class` or Java `enum` [declared] for the type index: each member is its constant. */
    private fun enumClassIndexed(declared: Declared): IndexedClass =
        IndexedClass(
            className = declared.located.qualified,
            enum = EnumForm.CONSTANTS,
            members = declared.declaration.entries.associateWith { it },
        )

    private fun sealedEnum(
        declared: Declared,
        extensible: Boolean,
    ) {
        val sealed = SealedEnum(declared, extensible, subtypes[declared.located].orEmpty(), located::isText)
        val mistakes = sealed.mistakes()
        mistakes.forEach {
            diagnostics.error(
                code = Code.ANNOTATION_ARGUMENT,
                message = it.message,
                location = it.location,
                hint = sealed.hint(),
            )
        }

        if (mistakes.isEmpty()) {
            export(
                declared = declared,
                type =
                    TypeDecl.Enum(
                        members = sealed.wires,
                        extensible = extensible,
                        description = declared.description,
                    ),
                indexed = sealed.indexed(),
            )
        }
    }

    /**
     * Exports the shape `@Shape(source = X::class, partial)` on [declared].
     *
     * Its source is an exported type or a type of the base.
     */
    private fun shape(
        declared: Declared,
        usage: RialtoAnnotation,
    ) {
        parameters(declared, Place.SHAPE_PROPERTY)
        val source = source(declared, usage) ?: return
        if (!constructed(declared, usage)) {
            return
        }

        onlyProperties(declared)
        val partial = arguments(declared).flag(usage, "partial")
        val exported =
            exportShape(
                declared = declared,
                shape =
                    Shape(
                        source = source,
                        partial = partial,
                        properties =
                            declared.parameters.associate { (param, annotations) ->
                                param.name to reader.shapeProperty(declared, param, annotations)
                            },
                        description = declared.description,
                    ),
            )

        if (exported) {
            derive(declared, Derived.Kind.SHAPE, partial)
        }
    }

    /** Whether [declared] is a `value class`, or an `inline class` as Kotlin wrote it before; it becomes a wrapper. */
    private fun isValueClass(declared: Declared): Boolean = declared.declaration.modifiers.any(VALUE_CLASS::contains)

    /**
     * Whether [declared] can hold the properties that [usage] exports; reported when not.
     *
     * It needs a primary constructor, whose parameters are its properties, or in Java to be a record. It may be neither
     * abstract nor sealed, so that it has values of its own.
     */
    private fun constructed(
        declared: Declared,
        usage: RialtoAnnotation,
    ): Boolean {
        if (declared.lacksConstructor) {
            invalid(
                declared = declared,
                message = "@${usage.name} on ${declared.name} needs ${declared.dialect.properties}",
            )
            return false
        }

        val modifier = abstraction(declared)
        if (modifier != null) {
            invalid(
                declared = declared,
                message =
                    "@${usage.name} on ${declared.name} needs a class with values of its own: it is $modifier",
                hint = "Annotate a class that is not abstract or sealed",
            )
        }

        return modifier == null
    }

    /** Returns `abstract` or `sealed` when [declared] has no values of its own, only those of its subtypes. */
    private fun abstraction(declared: Declared): String? =
        declared.declaration.modifiers.firstOrNull(ABSTRACT::contains)

    /**
     * Reads the properties of [declared].
     *
     * Each is described by its `@property` or `@param` in the documentation of the class, or else by the documentation
     * comment right before the parameter.
     */
    private fun properties(declared: Declared): Map<String, Property> {
        val documented = declared.doc?.properties.orEmpty()
        return declared.parameters.associate { (param, annotations) ->
            param.name to
                reader
                    .property(declared, param, annotations)
                    .copy(description = documented[param.name] ?: description(declared, param))
        }
    }

    /** Returns the main text of the documentation comment right before [param] of [declared], or null without one. */
    private fun description(
        declared: Declared,
        param: Parameter,
    ): String? =
        param.doc?.let {
            DocComment
                .parse(
                    it,
                    javadoc = declared.located.isJava,
                ).description
                .takeIf(String::isNotEmpty)
        }

    /**
     * Reports each parameter of [declared] that declares no property: in Kotlin one without `val` or `var`.
     *
     * A serializer reads and writes the properties of a class, so the contract would hold one the class does not have.
     */
    private fun onlyProperties(declared: Declared) {
        declared.parameters
            .filterNot { (param, _) -> param.property }
            .forEach { (param, _) ->
                invalid(
                    declared = declared,
                    message = "${declared.name}.${param.name}: a parameter without val or var declares no property",
                    hint = "Declare it with val, or take it out of the constructor",
                    parameter = param.name,
                )
            }
    }

    /**
     * Returns a reader of the arguments of the annotations on [declared], or on its [parameter] when given.
     *
     * An annotation on the class is read outside its body, one on a parameter inside it. Mistakes are `RIALTO-E003`.
     */
    private fun arguments(
        declared: Declared,
        parameter: String? = null,
    ): Arguments {
        val scope = if (parameter == null) declared.outside else declared.inside
        return Arguments(constants, scope) { message ->
            invalid(declared = declared, message = "${subject(declared, parameter)}: $message", parameter = parameter)
        }
    }

    /** Returns what a finding is about: the class [declared], or its [parameter] as `Class.parameter`. */
    private fun subject(
        declared: Declared,
        parameter: String?,
    ): String = listOfNotNull(declared.name, parameter).joinToString(".")

    /** Reports [message] about [declared] as `RIALTO-E003`, at the line of its [parameter] when it is about one. */
    private fun invalid(
        declared: Declared,
        message: String,
        hint: String? = null,
        parameter: String? = null,
    ) {
        diagnostics.error(
            code = Code.ANNOTATION_ARGUMENT,
            message = message,
            location = declared.location(parameter),
            hint = hint,
        )
    }

    private companion object {
        /** The annotations of [TYPES] that export the parameters of a class as properties. */
        val CONSTRUCTED = setOf(AnnotationNames.ENTITY, AnnotationNames.VALUE_OBJECT, AnnotationNames.PROJECTION)

        /** The annotations that export a class as a type. */
        val TYPES = CONSTRUCTED + setOf(AnnotationNames.UNION, AnnotationNames.ENUMERATION)

        /** The annotations that export a class: as a type, or as a shape. */
        val EXPORTS = TYPES + AnnotationNames.SHAPE
        val VALUE_CLASS = setOf("value", "inline")
        val ABSTRACT = listOf("abstract", "sealed")
    }
}
