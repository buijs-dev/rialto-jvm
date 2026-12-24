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

import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Location
import dev.buijs.rialto.core.index.api.TypeIndex.IndexedClass
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.Shape
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.export.annotations.AnnotationArguments
import dev.buijs.rialto.export.annotations.AnnotationNames
import dev.buijs.rialto.export.annotations.AnnotationPlace
import dev.buijs.rialto.export.annotations.RialtoAnnotation
import dev.buijs.rialto.export.annotations.RialtoAnnotations
import dev.buijs.rialto.export.annotations.lowerFirst
import dev.buijs.rialto.export.constants.SourceConstants
import dev.buijs.rialto.export.jvmsource.DocComment
import dev.buijs.rialto.export.jvmsource.Parameter
import dev.buijs.rialto.export.jvmsource.SourceFile
import dev.buijs.rialto.export.jvmsource.TypeRef
import dev.buijs.rialto.export.names.JvmTypeMeaning
import dev.buijs.rialto.export.names.SourceClass
import dev.buijs.rialto.export.names.SourceClasses
import dev.buijs.rialto.export.names.SourceName
import dev.buijs.rialto.export.names.SourceScope

/**
 * Scans annotated Kotlin and Java classes into the [types] and [shapes] of the domain profile.
 *
 * Each mistake in the annotations becomes a finding in [diagnostics]. The finding points at the class or property with
 * the mistake, and uses the words of its language. Call [run] once.
 *
 * @param baseTypes the types of the base contract, which properties and shapes may also refer to
 */
internal class ExportScan(
    private val files: List<SourceFile>,
    private val baseTypes: Map<String, TypeDecl>,
    private val diagnostics: ExportDiagnostics,
) {
    val types = linkedMapOf<String, TypeDecl>()
    val shapes = linkedMapOf<String, Shape>()

    /** The class of each exported type and shape, for the type index. */
    val typeClasses = linkedMapOf<String, IndexedClass>()
    val shapeClasses = linkedMapOf<String, IndexedClass>()

    /** The exported shapes and projections, with the types their classes declare, to compare with their sources. */
    val derived = mutableListOf<ExportDerived>()

    private val located = SourceClasses(files)
    private val constants = SourceConstants(files, located)

    private val resolver = RialtoAnnotations(located)

    /**
     * Every class, object, interface and record. Unannotated ones count too, because variants and enums need no
     * annotation.
     */
    private val declarations = located.all.map { ExportClass(it, resolver) }

    private val classes = declarations.filter { it.annotations.isNotEmpty() }
    private val byLocation = declarations.associateBy { it.located }

    /** The direct subtypes of each class, found through the supertypes that their declarations name. */
    private val subtypes =
        declarations
            .flatMap { declared -> located.supertypes(declared.located).map { it to declared } }
            .groupBy({ it.first }, { it.second })

    /** The properties of each class, including those of its superclasses. */
    private val properties = ClassProperties(located, byLocation::getValue)

    /** The classes annotated as a type. A property may name these, and the [variants] of unions. */
    private val exported = classes.filter { it.annotations.keys.any(TYPES::contains) }.map { it.located }.toSet()
    private val variants =
        classes
            .filter { it.annotation(AnnotationNames.UNION) != null }
            .flatMap { subtypes[it.located].orEmpty() }
            .map { it.located }
            .toSet()

    /**
     * The classes that directly implement an enum in the sealed form.
     *
     * These are its members and its holder for an unknown value, but also classes that do not belong there.
     */
    private val members =
        classes
            .filter { it.annotation(AnnotationNames.ENUMERATION) != null }
            .flatMap { subtypes[it.located].orEmpty() }
            .map { it.located }
            .toSet()

    /** The classes that export nothing, because their annotations do not fit their place. */
    private val refused = mutableSetOf<ExportClass>()

    /**
     * The classes whose parameters need no further check.
     *
     * Most of them were checked against a place, either their own or that of a class that inherits their parameters.
     * The others belong to a class that was refused.
     */
    private val checked = mutableSetOf<ExportClass>()

    /**
     * The class that exports each type or shape, by name.
     *
     * The first class with a name owns it. A later class with the same name exports nothing. It is reported once, which
     * [conflicting] keeps track of.
     */
    private val typeOwners = mutableMapOf<String, ExportClass>()
    private val shapeOwners = mutableMapOf<String, ExportClass>()
    private val conflicting = mutableSetOf<ExportClass>()

    private val reader =
        PropertyReader(
            constants = constants,
            diagnostics = diagnostics,
            meet = ::meet,
        )

    /** Returns the location of the class that exports the type [name]. */
    fun typeLocation(name: String): Location = typeOwners.getValue(name).location

    /** Returns the location of the class that exports the shape [name]. */
    fun shapeLocation(name: String): Location = shapeOwners.getValue(name).location

    /**
     * Returns the source location of the element that [pointer] points at in the exported contract.
     *
     * For a property, this is the line of its declaration, which is in a superclass when the property is inherited. For
     * anything else in an exported type or shape, it is the line of the class.
     *
     * The result is null when no class exports the element, such as for a section of the base. For example:
     * `/types/Order/properties/code` points at the property `code` of `Order`.
     */
    fun sourceOf(pointer: String): Location? {
        val segments = pointer.split('/').drop(1).map { it.replace("~1", "/").replace("~0", "~") }
        val owners = mapOf("types" to typeOwners, "shapes" to shapeOwners)[segments.firstOrNull()]
        val declared = owners?.get(segments.getOrNull(1)) ?: return null
        val property = segments.getOrNull(PROPERTY_AT).takeIf { segments.getOrNull(PROPERTY_AT - 1) == "properties" }
        val owned = properties.of(declared).firstOrNull { it.parameter.name == property }
        return owned?.owner?.location(property) ?: declared.location
    }

    fun run() {
        ExportAnnotationChecks(resolver, diagnostics).check(files, declarations)
        // Every class is placed before any is exported, so the order of the sources does not matter.
        val placed = classes.filter(::fits)
        placed.forEach(::type)
        placed.forEach { declared -> declared.annotation(AnnotationNames.SHAPE)?.let { shape(declared, it) } }
        declarations.filterNot(checked::contains).forEach { ownParameters(it, AnnotationPlace.PARAMETER) }
    }

    /**
     * Checks whether the annotations on the class [declared] fit its [place], and reports those that do not.
     *
     * A class exports at most one type or shape, and has only the annotations that its place takes
     * (docs/annotations.md). A class that does not fit exports nothing, and its parameters are not checked.
     */
    private fun fits(declared: ExportClass): Boolean {
        val kinds = EXPORTS.filter { declared.annotation(it) != null }
        if (kinds.size > 1) {
            val annotations = kinds.joinToString(" and ") { "@$it" }
            diagnostics.invalid(
                declared = declared,
                message = "${declared.name}: $annotations exclude each other: a class exports one type or shape",
            )
        }

        val place = place(declared)
        val misplaced = declared.annotations.keys.filterNot(place.annotations::contains)
        misplaced.forEach {
            diagnostics.invalid(
                declared = declared,
                message = "${declared.name}: @$it does not go on ${place.title}",
                hint = place.takes,
            )
        }

        val fits = kinds.size < 2 && misplaced.isEmpty()
        if (!fits) {
            refused += declared
            checked += properties.superclasses(declared) + declared
        }

        return fits
    }

    /** Returns the place of [declared], which determines the annotations it may have. */
    private fun place(declared: ExportClass): AnnotationPlace =
        when {
            declared.located in variants -> AnnotationPlace.VARIANT
            declared.located in members -> AnnotationPlace.MEMBER
            declared.isEnumClass() -> AnnotationPlace.ENUM_CLASS
            else -> AnnotationPlace.CLASS
        }

    /**
     * Reports each Rialto annotation that [place] does not take on a parameter of [declared] or its superclasses.
     *
     * The parameters of a superclass are properties of [declared] too, so the same place applies to them.
     */
    private fun parameters(
        declared: ExportClass,
        place: AnnotationPlace,
    ) = (properties.superclasses(declared) + declared).forEach { ownParameters(it, place) }

    /**
     * Reports each Rialto annotation that [place] does not take on a parameter that [declared] itself declares.
     *
     * `@Decimal` is also reported on a parameter that is not a `BigDecimal`, because it sets the precision and scale of
     * a decimal number.
     */
    private fun ownParameters(
        declared: ExportClass,
        place: AnnotationPlace,
    ) {
        checked += declared
        declared.parameters.forEach { (param, annotations) ->
            val subject = "${declared.name}.${param.name}"
            annotations.keys.filterNot(place.annotations::contains).forEach {
                diagnostics.invalid(
                    declared = declared,
                    message = "$subject: @$it does not go on ${place.title}",
                    hint = place.takes,
                    parameter = param.name,
                )
            }

            val decimal = AnnotationNames.DECIMAL in annotations && AnnotationNames.DECIMAL in place.annotations
            if (decimal && meet(param.type, declared.inside) != JvmTypeMeaning.Outside(BIG_DECIMAL)) {
                diagnostics.invalid(
                    declared = declared,
                    message = "$subject: @Decimal is for a BigDecimal, not for '${param.type}'",
                    hint = "Declare it as a BigDecimal, or take @Decimal off",
                    parameter = param.name,
                )
            }
        }
    }

    /** Exports the type that [declared] declares, if it has an annotation of [TYPES]. */
    private fun type(declared: ExportClass) {
        val annotation = TYPES.mapNotNull(declared::annotation).singleOrNull() ?: return
        if (annotation.name in CONSTRUCTED) {
            onlyProperties(declared)
            knownSuperclass(declared)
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
     * Exports [type] under the name of [declared], and returns whether it was exported.
     *
     * The contract names a type by its simple name. When another class already exports a type with that name,
     * [declared] is reported as `RIALTO-E002` instead.
     */
    private fun export(
        declared: ExportClass,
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

    /**
     * Exports [shape] under the name of [declared], and returns whether it was exported.
     *
     * A name that another shape already has is reported in the same way as in [export].
     */
    private fun exportShape(
        declared: ExportClass,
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
     * Returns whether [declared] is the first class of its name among [owners], and so owns that name.
     *
     * A later class with the same name is reported as `RIALTO-E002`, only once.
     */
    private fun owns(
        owners: MutableMap<String, ExportClass>,
        declared: ExportClass,
        what: String,
    ): Boolean {
        val owner = owners.getOrPut(declared.name) { declared }
        if (owner !== declared && conflicting.add(declared)) {
            diagnostics.error(
                code = Code.EXPORT_CONFLICT,
                message =
                    "'${declared.name}' is exported as $what by two classes, ${declared.located.qualified} here and " +
                        "${owner.located.qualified} at ${owner.location}",
                location = declared.location,
                hint = "The contract names $what by its simple name: rename one of them",
            )
        }

        return owner === declared
    }

    /**
     * Returns what the property type [type], written in [scope], stands for, and exports it if it is an enum class.
     *
     * **Lookup.** The name is looked up in the sources first, in the way the compiler does it. Otherwise it is a type
     * of the base, by its simple name. Otherwise it is a class outside the sources, by its qualified name.
     *
     * **Allowed types.** A property may name an enum class, a class annotated as a type, or a variant of a union. It
     * may also name a type of the base.
     *
     * **Enum classes.** An enum class needs no annotation, because the first property that names it exports it. This
     * also happens when the class of that property turns out to be wrong. That does no harm, because any error stops
     * the export.
     *
     * **Order.** The check for an enum class comes first, because an enum class with a Rialto annotation is an
     * annotated class too.
     */
    private fun meet(
        type: TypeRef,
        scope: SourceScope,
    ): JvmTypeMeaning {
        val path = type.name.split('.')
        val found =
            when (val named = located.named(path, scope)) {
                is SourceName.Class -> byLocation.getValue(named.located)
                is SourceName.Alias -> return JvmTypeMeaning.Alias(path.last())
                is SourceName.TypeParameter -> return JvmTypeMeaning.TypeParameter(named.name)
                null -> return outside(path, scope)
            }

        if (found.isEnumClass()) {
            export(declared = found, type = found.enumClass(), indexed = found.enumClassIndexed())
            return JvmTypeMeaning.Known(name = found.name, enum = true)
        }

        return if (isType(found.located)) {
            JvmTypeMeaning.Known(name = found.name, enum = found.annotation(AnnotationNames.ENUMERATION) != null)
        } else {
            JvmTypeMeaning.Unexported(name = found.name, shape = found.annotation(AnnotationNames.SHAPE) != null)
        }
    }

    /**
     * Returns whether [found] is a type of the contract.
     *
     * That is a class annotated as a type, or a variant of a union.
     */
    private fun isType(found: SourceClass): Boolean = found in exported || found in variants

    /**
     * Returns what [path] names in [scope] when it is not a class of the sources.
     *
     * It is a type of the base when the base has a type with the same simple name. That does not apply to a qualified
     * name that the dialect knows, such as `kotlin.String`. In all other cases it is the class outside the sources with
     * that qualified name.
     */
    private fun outside(
        path: List<String>,
        scope: SourceScope,
    ): JvmTypeMeaning {
        val qualified = located.outside(path, scope)
        val simpleName = qualified.substringAfterLast('.')
        val base = qualified !in scope.dialect.known && simpleName in baseTypes
        return if (base) {
            JvmTypeMeaning.Known(name = simpleName, enum = baseTypes[simpleName] is TypeDecl.Enum)
        } else {
            JvmTypeMeaning.Outside(qualified)
        }
    }

    /**
     * Returns the simple name of the type that the argument `source` of [usage] on [declared] refers to.
     *
     * The argument is a class literal. It must name a class of the sources that is annotated as a type or is a variant,
     * or a type of the base. Anything else is reported as `RIALTO-E004`, and the result is null.
     *
     * The result is also null when the argument is missing or is not a class literal, which is reported elsewhere.
     */
    private fun source(
        declared: ExportClass,
        usage: RialtoAnnotation,
    ): String? {
        val path = arguments(declared).classLiteral(usage, "source") ?: return null
        val named = located.named(path, declared.outside)
        val found = (named as? SourceName.Class)?.located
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
        declared: ExportClass,
        usage: RialtoAnnotation,
    ) {
        parameters(declared, AnnotationPlace.ENTITY_PROPERTY)
        if (!constructed(declared, usage)) {
            return
        }

        val identity =
            properties
                .of(
                    declared,
                ).filter { AnnotationNames.IDENTITY in it.annotations }
                .map { it.parameter.name }
        if (identity.isEmpty()) {
            diagnostics.invalid(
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
     * Exports the value object [declared], either as a wrapper or with properties.
     *
     * A wrapper is a `value class` or a class with `@ValueObject(wraps = true)`. Its one property must be a scalar,
     * which becomes `wraps` in the contract, or `decimal(p,s)` with `@Decimal`. Any other class is exported with its
     * properties.
     *
     * A wrapper of anything else is reported. A serializer writes a value class as the value it wraps, and the contract
     * can only express that for a scalar.
     */
    private fun value(
        declared: ExportClass,
        usage: RialtoAnnotation,
    ) {
        val arguments = arguments(declared)
        val invariant = arguments.text(usage, "invariant")
        val asked = arguments.flag(usage, "wraps")
        val wrapped = properties.of(declared).singleOrNull()?.takeIf { asked || isValueClass(declared) }
        val wraps = wrapped?.let { reader.wraps(it.owner, it.parameter, it.annotations) }
        parameters(declared, if (wrapped == null) AnnotationPlace.VALUE_PROPERTY else AnnotationPlace.WRAPPED)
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
            diagnostics.invalid(
                declared = declared,
                message = "@ValueObject(wraps = true) on ${declared.name} needs exactly one property, of a scalar",
            )
            return
        }

        if (wrapped != null) {
            diagnostics.invalid(
                declared = declared,
                message = "value class ${declared.name} wraps '${wrapped.parameter.type}', which is no scalar",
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
     * The source is an exported type or a type of the base. The path of each property is the value of its `@Source`, or
     * its own name when it has none.
     */
    private fun projection(
        declared: ExportClass,
        usage: RialtoAnnotation,
    ) {
        parameters(declared, AnnotationPlace.PROJECTION_PROPERTY)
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
                            properties.of(declared).associate { property ->
                                val name = property.parameter.name
                                val source =
                                    property.annotations[AnnotationNames.SOURCE]?.let {
                                        arguments(property.owner, name).text(it, AnnotationNames.VALUE)
                                    }

                                name to (source ?: name)
                            },
                        description = declared.description,
                    ),
            )

        if (exported) {
            derive(declared, ExportDerived.Kind.PROJECTION)
        }
    }

    /**
     * Records the types that the shape or projection [declared] gives its properties, to compare them with its source.
     */
    private fun derive(
        declared: ExportClass,
        kind: ExportDerived.Kind,
        partial: Boolean = false,
    ) {
        derived +=
            ExportDerived(
                name = declared.name,
                location = declared.location,
                kind = kind,
                partial = partial,
                properties =
                    properties.of(declared).map {
                        ExportDerived.Typed(
                            name = it.parameter.name,
                            type = reader.typeOf(it.owner, it.parameter, it.annotations),
                            nullable = it.parameter.type.nullable,
                            location = it.owner.location(it.parameter.name),
                        )
                    },
            )
    }

    /**
     * Exports [declared] as a union, with the direct subtypes of the sealed type as its variants.
     *
     * A subtype without `@Entity` or `@ValueObject` is exported as a value.
     *
     * These mistakes are reported, and the union is then not exported:
     *
     * - The type is not sealed. Only a sealed type knows all its subtypes.
     * - The union has fewer than two variants (`RIALTO-E004`).
     * - Two variants have the same discriminator value.
     */
    private fun union(
        declared: ExportClass,
        usage: RialtoAnnotation,
    ) {
        if ("sealed" !in declared.declaration.modifiers) {
            diagnostics.invalid(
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
            diagnostics.invalid(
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

    /**
     * Returns the discriminator value of [variant].
     *
     * This is the value of its `@Variant`, or else its class name with a lower-case first letter.
     */
    private fun discriminatorValue(variant: ExportClass): String =
        variant.annotation(AnnotationNames.VARIANT)?.let { arguments(variant).text(it, AnnotationNames.VALUE) }
            ?: variant.name.lowerFirst()

    /**
     * Exports a variant of [union] as a value, unless it has `@Entity` or `@ValueObject`.
     *
     * The variant must be a class with a primary constructor, a record or an `object`. An `object` or a record without
     * components is a variant without properties. A variant that is abstract, sealed, an enum class or a value class is
     * reported.
     *
     * A variant whose annotations do not fit its place is skipped, because it has already been reported.
     */
    private fun variant(
        union: ExportClass,
        variant: ExportClass,
    ) {
        val annotations = variant.annotations
        val exported = AnnotationNames.ENTITY in annotations || AnnotationNames.VALUE_OBJECT in annotations
        if (exported || variant in refused) {
            return
        }

        val modifier = abstraction(variant)
        if (modifier != null) {
            diagnostics.invalid(
                declared = variant,
                message = "${variant.name}, a variant of ${union.name}, is $modifier: a variant has values of its own",
                hint = "Let the subtypes of ${variant.name} implement ${union.name} instead",
            )
            return
        }

        if (variant.isEnumClass()) {
            diagnostics.invalid(
                declared = variant,
                message =
                    "${variant.name}, a variant of ${union.name}, is an enum class: a variant is an entity or a value",
            )
            return
        }

        if (isValueClass(variant)) {
            diagnostics.invalid(
                declared = variant,
                message =
                    "${variant.name}, a variant of ${union.name}, is a value class: a variant is an object, and a " +
                        "value class is written as the value it wraps",
                hint = "Declare a data class to hold the value as a property",
            )
            return
        }

        parameters(variant, AnnotationPlace.VALUE_PROPERTY)

        if (variant.lacksConstructor) {
            diagnostics.invalid(
                declared = variant,
                message = "${variant.name}, a variant of ${union.name}, needs ${variant.dialect.properties}",
            )
        } else {
            onlyProperties(variant)
            knownSuperclass(variant)
            export(
                declared = variant,
                type = TypeDecl.Value(properties = properties(variant), description = variant.description),
            )
        }
    }

    /**
     * Exports `@Enumeration` on an `enum class`, a Java `enum` or a sealed interface.
     *
     * Only the sealed form may be extensible. An extensible enum class is reported, because it cannot hold an unknown
     * value (K2.7).
     */
    private fun annotatedEnum(
        declared: ExportClass,
        usage: RialtoAnnotation,
    ) {
        val name = declared.name
        val dialect = declared.dialect
        val extensible = arguments(declared).flag(usage, "extensible")
        when {
            declared.isSealedInterface() -> {
                sealedEnum(declared, extensible)
            }
            !declared.isEnumClass() -> {
                diagnostics.invalid(declared = declared, message = "@Enumeration on $name needs ${dialect.enumForms}")
            }
            extensible -> {
                diagnostics.invalid(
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
                export(declared = declared, type = declared.enumClass(), indexed = declared.enumClassIndexed())
            }
        }
    }

    private fun sealedEnum(
        declared: ExportClass,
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
     * The source is an exported type or a type of the base.
     */
    private fun shape(
        declared: ExportClass,
        usage: RialtoAnnotation,
    ) {
        parameters(declared, AnnotationPlace.SHAPE_PROPERTY)
        val source = source(declared, usage) ?: return
        if (!constructed(declared, usage)) {
            return
        }

        onlyProperties(declared)
        knownSuperclass(declared)
        val partial = arguments(declared).flag(usage, "partial")
        val exported =
            exportShape(
                declared = declared,
                shape =
                    Shape(
                        source = source,
                        partial = partial,
                        properties =
                            properties.of(declared).associate {
                                it.parameter.name to reader.shapeProperty(it.owner, it.parameter, it.annotations)
                            },
                        description = declared.description,
                    ),
            )

        if (exported) {
            derive(declared, ExportDerived.Kind.SHAPE, partial)
        }
    }

    /** Returns whether [declared] is a `value class`, or an `inline class` in the older syntax of Kotlin. */
    private fun isValueClass(declared: ExportClass): Boolean = declared.declaration.modifiers.any(VALUE_CLASS::contains)

    /**
     * Checks whether [declared] can hold the properties that [usage] exports, and reports it when it cannot.
     *
     * A Kotlin class needs a primary constructor, whose parameters are its properties. A Java class must be a record.
     * An `object` is accepted as a class without properties.
     *
     * An abstract or sealed class is reported, because it has no values of its own.
     */
    private fun constructed(
        declared: ExportClass,
        usage: RialtoAnnotation,
    ): Boolean {
        if (declared.lacksConstructor) {
            diagnostics.invalid(
                declared = declared,
                message = "@${usage.name} on ${declared.name} needs ${declared.dialect.properties}",
            )
            return false
        }

        val modifier = abstraction(declared)
        if (modifier != null) {
            diagnostics.invalid(
                declared = declared,
                message =
                    "@${usage.name} on ${declared.name} needs a class with values of its own: it is $modifier",
                hint = "Annotate a class that is not abstract or sealed",
            )
        }

        return modifier == null
    }

    /**
     * Returns `abstract` or `sealed` when [declared] has that modifier, or null otherwise.
     *
     * Such a class has no values of its own, only those of its subtypes.
     */
    private fun abstraction(declared: ExportClass): String? =
        declared.declaration.modifiers.firstOrNull(ABSTRACT::contains)

    /**
     * Reads the properties of [declared], including those of its superclasses.
     *
     * The description of a property comes from the first of these that exists:
     *
     * 1. the `@property` or `@param` tag in the documentation of [declared]
     * 2. the same tag in the documentation of the superclass that declares the property
     * 3. the documentation comment right before the parameter
     */
    private fun properties(declared: ExportClass): Map<String, Property> {
        val documented = declared.doc?.properties.orEmpty()
        return properties.of(declared).associate {
            val name = it.parameter.name
            val description =
                documented[name] ?: it.owner.doc
                    ?.properties
                    ?.get(name)
            name to
                reader
                    .property(it.owner, it.parameter, it.annotations)
                    .copy(description = description ?: description(it.owner, it.parameter))
        }
    }

    /** Returns the main text of the documentation comment right before [param], or null when there is no such text. */
    private fun description(
        declared: ExportClass,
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
     * Reports each constructor parameter of [declared] that declares no property.
     *
     * In Kotlin this is a parameter without `val` or `var`. A serializer reads and writes the properties of a class, so
     * the contract would describe a property that the class does not have.
     *
     * A parameter that only passes a value on to an inherited property is allowed, see [ClassProperties.of].
     */
    private fun onlyProperties(declared: ExportClass) {
        properties
            .of(declared)
            .map { it.parameter }
            .filterNot { it.property }
            .forEach { param ->
                diagnostics.invalid(
                    declared = declared,
                    message = "${declared.name}.${param.name}: a parameter without val or var declares no property",
                    hint = "Declare it with val, or take it out of the constructor",
                    parameter = param.name,
                )
            }
    }

    /** Reports a superclass of [declared] that is not in the sources, because its properties are then unknown. */
    private fun knownSuperclass(declared: ExportClass) {
        properties.unknownSuperclass(declared)?.let {
            diagnostics.invalid(
                declared = declared,
                message = "${declared.name}: its superclass '$it' is not in the sources, so its properties are unknown",
                hint = "Add the directory of ${it.simpleName} to the sources; a typealias is not read",
            )
        }
    }

    /**
     * Returns a reader for the arguments of the annotations on [declared], or on its [parameter] when that is not null.
     *
     * The arguments of an annotation on the class are read in the scope outside its body. Those of an annotation on a
     * parameter are read in the scope inside it. Mistakes are reported as `RIALTO-E003`.
     */
    private fun arguments(
        declared: ExportClass,
        parameter: String? = null,
    ): AnnotationArguments {
        val scope = if (parameter == null) declared.outside else declared.inside
        return AnnotationArguments(constants, scope) { message ->
            diagnostics.invalid(
                declared = declared,
                message = "${declared.subject(parameter)}: $message",
                parameter = parameter,
            )
        }
    }

    private companion object {
        /** The annotations of [TYPES] that export the parameters of a class as properties. */
        val CONSTRUCTED = setOf(AnnotationNames.ENTITY, AnnotationNames.VALUE_OBJECT, AnnotationNames.PROJECTION)

        /** The annotations that export a class as a type. */
        val TYPES = CONSTRUCTED + setOf(AnnotationNames.UNION, AnnotationNames.ENUMERATION)

        /** The annotations that export a class, either as a type or as a shape. */
        val EXPORTS = TYPES + AnnotationNames.SHAPE

        /** The index of the segment that names a property in a JSON Pointer such as `/types/Order/properties/code`. */
        const val PROPERTY_AT = 3
        val VALUE_CLASS = setOf("value", "inline")
        val ABSTRACT = listOf("abstract", "sealed")
    }
}
