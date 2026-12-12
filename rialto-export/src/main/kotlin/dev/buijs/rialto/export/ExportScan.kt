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
 * One scan of annotated Kotlin and Java classes into the sections of the domain profile: [types] and [shapes]. Each
 * mistake in the annotations is a finding in [diagnostics], at the class it is about, in the words of its language.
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

    /** The exported shapes and projections, with the types their classes declare, to hold against their sources. */
    val derived = mutableListOf<Derived>()

    private val located = Classes(files)
    private val constants = Constants(files, located)

    private val resolver = RialtoAnnotations(located)

    /** Every class, object and interface, annotated or not: variants and enums need no annotation. */
    private val declarations = located.all.map { Declared(it, resolver) }

    private val classes = declarations.filter { it.annotations.isNotEmpty() }
    private val byLocation = declarations.associateBy { it.located }

    /** The classes that implement or extend each class, directly, as their declarations name it. */
    private val subtypes =
        declarations
            .flatMap { declared -> located.supertypes(declared.located).map { it to declared } }
            .groupBy({ it.first }, { it.second })

    /** The classes annotated as a type, and the variants of the unions, which a property may name. */
    private val exported = classes.filter { it.annotations.keys.any(TYPES::contains) }.map { it.located }.toSet()
    private val variants =
        classes
            .filter { it.annotation("Union") != null }
            .flatMap { subtypes[it.located].orEmpty() }
            .map { it.located }
            .toSet()

    /** The members of the enums in the sealed form. */
    private val members =
        classes
            .filter { it.annotation("Enum") != null }
            .flatMap { subtypes[it.located].orEmpty() }
            .map { it.located }
            .toSet()

    /** The classes whose annotations do not fit their place, which export nothing. */
    private val refused = mutableSetOf<Declared>()

    /** The classes whose parameters are checked against their place, each once. */
    private val checked = mutableSetOf<Declared>()

    /** The class that exports each type, and each shape, by its name: the first; a second is reported, not exported. */
    private val typeOwners = mutableMapOf<String, Declared>()
    private val shapeOwners = mutableMapOf<String, Declared>()
    private val conflicting = mutableSetOf<Declared>()

    private val reader =
        PropertyReader(
            constants = constants,
            diagnostics = diagnostics,
            meet = ::meet,
        )

    /** Where the class that exports the type [name] is declared. */
    fun typeLocation(name: String): Location = typeOwners.getValue(name).location

    /** Where the class that exports the shape [name] is declared. */
    fun shapeLocation(name: String): Location = shapeOwners.getValue(name).location

    fun run() {
        declarations.forEach(::signatures)
        // Every class is placed before any is exported, so the order of the sources does not matter.
        val placed = classes.filter(::fits)
        placed.forEach(::type)
        placed.forEach { declared -> declared.annotation("Shape")?.let { shape(declared, it) } }
        declarations.filterNot(checked::contains).forEach { parameters(it, Place.PARAMETER) }
    }

    /**
     * Each annotation of Rialto on [declared] and its parameters against its declaration, as Kotlin and Java check
     * it: every argument for a parameter, each once, every parameter without a default given, and the annotation
     * itself once, as none is repeatable.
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
     * Reports each annotation on [declared] or its parameters that an import of all of Rialto would bring, but that
     * its language finds elsewhere first or as well: `@Enum` is `kotlin.Enum`, or in Java ambiguous with
     * `java.lang.Enum`; beside `import module`, another import may bring a class of the name, see [RialtoAnnotations].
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
     * Whether the annotations on [declared] fit its [place]: one type or one shape at most, and only those the place
     * takes (docs/annotations.md). A class that does not fit is reported, and exports nothing.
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

    /** Where [declared] is, which tells the annotations it may have. */
    private fun place(declared: Declared): Place =
        when {
            declared.located in variants -> Place.VARIANT
            declared.located in members -> Place.MEMBER
            isEnumClass(declared) -> Place.ENUM_CLASS
            else -> Place.CLASS
        }

    /**
     * Reports each annotation of Rialto on a parameter of [declared] that [place] does not take, and `@Decimal` on a
     * type that is no `BigDecimal` of its own: it gives the precision and scale of a decimal number.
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

            val decimal = "Decimal" in annotations && "Decimal" in place.annotations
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

    /** The type that [declared] exports, by the one annotation of [TYPES] on it. */
    private fun type(declared: Declared) {
        val annotation = TYPES.mapNotNull(declared::annotation).singleOrNull() ?: return
        if (annotation.name in CONSTRUCTED) {
            onlyProperties(declared)
        }

        when (annotation.name) {
            "Entity" -> entity(declared, annotation)
            "Value" -> value(declared, annotation)
            "Projection" -> projection(declared, annotation)
            "Union" -> union(declared, annotation)
            // The one of TYPES that is left: `@Enum`.
            else -> annotatedEnum(declared, annotation)
        }
    }

    /**
     * Exports [type] under the name of [declared], and tells whether it did: a class with the name of a type that
     * another class exports is reported, as the contract names a type by its simple name.
     */
    private fun export(
        declared: Declared,
        type: TypeDecl,
    ): Boolean {
        val owns = owns(typeOwners, declared, "a type")
        if (owns) {
            types[declared.name] = type
        }

        return owns
    }

    /** Exports [shape] under the name of [declared], as [export] exports a type. */
    private fun exportShape(
        declared: Declared,
        shape: Shape,
    ): Boolean {
        val owns = owns(shapeOwners, declared, "a shape")
        if (owns) {
            shapes[declared.name] = shape
        }

        return owns
    }

    /** Whether [declared] exports its name among [owners]: as the first class of it. A second is reported once. */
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
     * Meets [type], the type of a property written in [scope], and tells what it stands for: the class of the sources
     * it names, as the compiler finds it, else a class outside them by its qualified name, else a type of the base by
     * its simple name. A property may name an enum class, a class annotated as a type, a variant of a union, or a type
     * of the base. An enum class needs no annotation: the first property that meets it exports it, so meeting one is no
     * mere question. That it is exported also when the class of the property turns out to be wrong does no harm: any
     * finding stops the export. An enum comes first: one with an annotation of Rialto is an annotated class too.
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
            export(declared = found, type = enumClass(found))
            return Met.Known(name = found.name, enum = true)
        }

        return if (isType(found.located)) {
            Met.Known(name = found.name, enum = found.annotation("Enum") != null)
        } else {
            Met.Unexported(name = found.name, shape = found.annotation("Shape") != null)
        }
    }

    /** Whether [found] is a type of the contract: a class annotated as one, or a variant of a union. */
    private fun isType(found: Located): Boolean = found in exported || found in variants

    /** A class outside the sources, which [path] names in [scope]: a type of the base when no other class is known. */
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
     * The type that the class literal `source` of [annotation] on [declared] names, by its simple name: a class of the
     * sources annotated as a type or a variant, or another class that is a type of the base. Any other is reported,
     * and null.
     */
    private fun source(
        declared: Declared,
        annotation: RialtoAnnotation,
    ): String? {
        val path = arguments(declared).classLiteral(annotation, "source") ?: return null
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
                    "@${annotation.name} on ${declared.name}: '$named' is not an exported type or a type of the base",
                location = declared.location,
            )
        }

        return source.takeIf { known }
    }

    private fun entity(
        declared: Declared,
        annotation: RialtoAnnotation,
    ) {
        parameters(declared, Place.ENTITY_PROPERTY)
        if (!constructed(declared, annotation)) {
            return
        }

        val identity = declared.parameters.filter { "Identity" in it.second }.map { it.first.name }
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
                    aggregateRoot = arguments.flag(annotation, "aggregateRoot"),
                    invariant = arguments.text(annotation, "invariant"),
                    properties = properties(declared),
                    description = declared.description,
                ),
        )
    }

    /**
     * A `value class`, or a class with `@Value(wraps = true)`, of one scalar property becomes a wrapper (`wraps`),
     * `decimal(p,s)` with `@Decimal`; any other class has properties. A wrapper of anything but one scalar is
     * reported: a serializer writes a value class as the value it wraps, which the contract only has for a scalar.
     */
    private fun value(
        declared: Declared,
        annotation: RialtoAnnotation,
    ) {
        val arguments = arguments(declared)
        val invariant = arguments.text(annotation, "invariant")
        val asked = arguments.flag(annotation, "wraps")
        val wrapped = declared.parameters.singleOrNull()?.takeIf { asked || isValueClass(declared) }
        val wraps = wrapped?.let { (param, annotations) -> reader.wraps(declared, param, annotations) }
        parameters(declared, if (wrapped == null) Place.VALUE_PROPERTY else Place.WRAPPED)
        if (wraps != null) {
            export(
                declared = declared,
                type = TypeDecl.Value(wraps = wraps, invariant = invariant, description = declared.description),
            )
            return
        }

        if (!constructed(declared, annotation)) {
            return
        }

        if (asked) {
            invalid(
                declared = declared,
                message = "@Value(wraps = true) on ${declared.name} needs exactly one property, of a scalar",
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

    /** `@Projection(source = X::class)`: properties of an exported type or a type of the base, by their paths. */
    private fun projection(
        declared: Declared,
        annotation: RialtoAnnotation,
    ) {
        parameters(declared, Place.PROJECTION_PROPERTY)
        val source = source(declared, annotation) ?: return
        if (!constructed(declared, annotation)) {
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
                                val from = annotations["From"]?.let { arguments(declared, param.name).text(it, "path") }
                                param.name to (from ?: param.name)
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
     * A union of the direct subtypes of a sealed type; a subtype without `@Entity` or `@Value` is a value. Only a
     * sealed type knows all its subtypes, so a union of any other type is reported.
     */
    private fun union(
        declared: Declared,
        annotation: RialtoAnnotation,
    ) {
        if ("sealed" !in declared.declaration.modifiers) {
            invalid(
                declared = declared,
                message = "@Union on ${declared.name} needs a sealed interface or a sealed class",
            )
            return
        }

        val discriminator = arguments(declared).text(annotation, "discriminator") ?: return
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

    /** The discriminator value of [variant]: that of its `@Variant`, else its name with a lower-case first letter. */
    private fun discriminatorValue(variant: Declared): String =
        variant.annotation("Variant")?.let { arguments(variant).text(it, "value") } ?: variant.name.lowerFirst()

    /**
     * A variant without `@Entity` or `@Value` is a value, which needs properties to read, even none. A variant that
     * does not fit its place is reported already, and an enum class is no entity or value.
     */
    private fun variant(
        union: Declared,
        variant: Declared,
    ) {
        val exported = variant.annotation("Entity") != null || variant.annotation("Value") != null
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
     * `@Enum` on an `enum class`, a Java `enum` or the sealed form. An extensible enum class cannot hold an unknown
     * value (K2.7), so it is refused.
     */
    private fun annotatedEnum(
        declared: Declared,
        annotation: RialtoAnnotation,
    ) {
        val name = declared.name
        val dialect = declared.dialect
        val extensible = arguments(declared).flag(annotation, "extensible")
        when {
            declared.isSealedInterface() -> {
                sealedEnum(declared, extensible)
            }
            !isEnumClass(declared) -> {
                invalid(declared = declared, message = "@Enum on $name needs ${dialect.enumForms}")
            }
            extensible -> {
                invalid(
                    declared = declared,
                    message =
                        "@Enum(extensible = true) on ${dialect.enumClass} $name: an ${dialect.enumClass} cannot " +
                            "hold an unknown value",
                    hint =
                        "Declare a sealed interface with a ${dialect.member} per member and " +
                            dialect.implementing(dialect.other, name),
                )
            }
            else -> {
                export(declared = declared, type = enumClass(declared))
            }
        }
    }

    /** Whether [declared] is an `enum class`, or a Java `enum`. */
    private fun isEnumClass(declared: Declared): Boolean = "enum" in declared.declaration.modifiers

    private fun enumClass(declared: Declared): TypeDecl.Enum =
        TypeDecl.Enum(members = declared.declaration.entries, description = declared.description)

    private fun sealedEnum(
        declared: Declared,
        extensible: Boolean,
    ) {
        val sealed = SealedEnum(declared, extensible, subtypes[declared.located].orEmpty())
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
            )
        }
    }

    /**
     * `@Shape(source = X::class, partial)`: a shape of an exported type or a type of the base, without lifecycle
     * semantics.
     */
    private fun shape(
        declared: Declared,
        annotation: RialtoAnnotation,
    ) {
        parameters(declared, Place.SHAPE_PROPERTY)
        val source = source(declared, annotation) ?: return
        if (!constructed(declared, annotation)) {
            return
        }

        onlyProperties(declared)
        val partial = arguments(declared).flag(annotation, "partial")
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

    /** True for a `value class`, or an `inline class` as Kotlin wrote it before, which becomes a wrapper. */
    private fun isValueClass(declared: Declared): Boolean = declared.declaration.modifiers.any(VALUE_CLASS::contains)

    /**
     * Whether [declared] has a primary constructor, whose parameters are its properties, or in Java is a record, and
     * is neither abstract nor sealed, so that it has values of its own; reported when not.
     */
    private fun constructed(
        declared: Declared,
        annotation: RialtoAnnotation,
    ): Boolean {
        if (declared.lacksConstructor) {
            invalid(
                declared = declared,
                message = "@${annotation.name} on ${declared.name} needs ${declared.dialect.properties}",
            )
            return false
        }

        val modifier = abstraction(declared)
        if (modifier != null) {
            invalid(
                declared = declared,
                message =
                    "@${annotation.name} on ${declared.name} needs a class with values of its own: it is $modifier",
                hint = "Annotate a class that is not abstract or sealed",
            )
        }

        return modifier == null
    }

    /** `abstract` or `sealed` when [declared] is a class without values of its own, only of its subtypes. */
    private fun abstraction(declared: Declared): String? =
        declared.declaration.modifiers.firstOrNull(ABSTRACT::contains)

    /**
     * The properties of [declared], each described by its `@property` or `@param` in the documentation of the class,
     * or else by the documentation comment right before it.
     */
    private fun properties(declared: Declared): Map<String, Property> {
        val documented = declared.doc?.properties.orEmpty()
        return declared.parameters.associate { (param, annotations) ->
            param.name to
                reader
                    .property(declared, param, annotations)
                    .copy(description = documented[param.name] ?: description(param))
        }
    }

    /** The main text of the documentation comment right before [param], or null without one. */
    private fun description(param: Parameter): String? =
        param.doc?.let { DocComment.parse(it).description.takeIf(String::isNotEmpty) }

    /**
     * Reports each parameter of [declared] that declares no property: in Kotlin one without `val` or `var`. A
     * serializer reads and writes the properties of a class, so the contract would hold one the class does not have.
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
     * The arguments of the annotations of [declared], written outside its body, or of its parameter [parameter],
     * written inside it; mistakes are `RIALTO-E003`.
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

    /** What a finding is about: the class [declared], or its [parameter]. */
    private fun subject(
        declared: Declared,
        parameter: String?,
    ): String = listOfNotNull(declared.name, parameter).joinToString(".")

    /** Reports [message] about [declared], at the line of its [parameter] when it is about one. */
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
        /** The annotations that export a class as a type. */
        val TYPES = setOf("Entity", "Value", "Projection", "Union", "Enum")

        /** The annotations that export a class: as a type, or as a shape. */
        val EXPORTS = TYPES + "Shape"

        /** The annotations of [TYPES] that export the parameters of a class. */
        val CONSTRUCTED = setOf("Entity", "Value", "Projection")
        val VALUE_CLASS = setOf("value", "inline")
        val ABSTRACT = listOf("abstract", "sealed")
    }
}
