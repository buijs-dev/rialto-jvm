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
package dev.buijs.rialto.core.profiles.mapping

import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.PropertyRelation
import dev.buijs.rialto.core.model.api.ShapeAs
import dev.buijs.rialto.core.model.api.ShapeProperty
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.core.model.api.TypeExpression
import dev.buijs.rialto.core.profiles.domain.DomainIdentities
import dev.buijs.rialto.core.utilities.orBug
import dev.buijs.rialto.core.validation.ContractTypes

/**
 * Resolves the [MappingJsonForm] and nested mapping targets of a contract property (M3.13, M4.1).
 *
 * For entities and references, this accounts for whether the property is sent as its identity, as the entity (or
 * command shape) itself, or as either.
 */
internal class MappingContractForm(
    private val contract: Contract,
) {
    private val types = ContractTypes(contract)
    private val identities = DomainIdentities(contract)

    /** The way an entity is sent: as its identity, as the entity itself, or as either. */
    private enum class EntityEncoding { IDENTITY, VALUE, EITHER }

    /** Returns the [MappingJsonForm] in which the contract property at [end] is sent, or null when unresolved. */
    fun formOf(end: MappingEnd): MappingJsonForm? = formOf(end.side.reference, end.path)

    /** Returns the form in which the property at [path] of the type or shape [owner] is sent, or null when unresolved. */
    fun formOf(
        owner: String,
        path: String,
    ): MappingJsonForm? {
        val property = types.resolvePath(owner, path)?.property ?: return null
        return formOf(property.typeExpression, encodingOf(shapeProperty(owner, path), property))
    }

    /** Returns the [MappingJsonForm] of a whole value of the type or shape [name], which is never only its identity. */
    fun formOf(name: String): MappingJsonForm =
        if (name in contract.shapes) {
            MappingJsonForm.Composite
        } else {
            formOf(TypeExpression.Named(name), EntityEncoding.VALUE).orBug("The type '$name' has no JSON form")
        }

    /** Returns the parsed [TypeExpression] of the resolved contract property at [end]. */
    fun expressionOf(end: MappingEnd): TypeExpression = propertyAt(end).typeExpression

    /**
     * Returns the types or shapes at the contract [end] of which one needs a mapping of its own.
     *
     * The result is empty when there is none. For a list, set or map, the type of the elements or values counts.
     *
     * An entity counts when it can be sent as the entity itself. An entity sent as a command counts as the shape of
     * that command. When it can be sent as its identity and that is a value object, the value object counts too.
     */
    fun ownTypesOf(end: MappingEnd): List<String> {
        val property = propertyAt(end)
        val shapeProperty = shapeProperty(end.side.reference, end.path)
        val encoding = encodingOf(shapeProperty, property)
        val commandShape = shapeProperty?.shape
        // A scalar maps by the table of M3.13; a contract has no collection of collections (`RIALTO-K006`).
        val contentType =
            when (val expression = expressionOf(end)) {
                is TypeExpression.ListOf -> expression.element
                is TypeExpression.SetOf -> expression.element
                is TypeExpression.MapOf -> expression.value
                else -> expression
            }

        return ownTypesOf(contentType, encoding, commandShape)
    }

    /** Returns the contract property at [end], whose path resolves. */
    private fun propertyAt(end: MappingEnd): Property =
        types
            .resolvePath(end.side.reference, end.path)
            .orBug("The path '${end.path}' of '${end.side.reference}' does not resolve")
            .property

    /**
     * Returns how the [property] is sent, given its [shapeProperty] when it belongs to a shape.
     *
     * A shape property declares this with `as`. Any other reference may be sent as its identity or as the entity.
     */
    private fun encodingOf(
        shapeProperty: ShapeProperty?,
        property: Property,
    ): EntityEncoding =
        when (shapeProperty?.asForm) {
            ShapeAs.IDENTITY -> {
                EntityEncoding.IDENTITY
            }
            ShapeAs.COMMAND, ShapeAs.VALUE -> {
                EntityEncoding.VALUE
            }
            // Both forms are only for a reference, whose mapping gives a `source` per form (L1.7, RIALTO-P032).
            else -> {
                if (property.relation == PropertyRelation.REFERENCE) {
                    EntityEncoding.EITHER
                } else {
                    EntityEncoding.VALUE
                }
            }
        }

    /** Returns the shape property at [path] of [owner], or null when the owner is not a shape. */
    private fun shapeProperty(
        owner: String,
        path: String,
    ): ShapeProperty? = contract.shapes[owner]?.properties?.get(path)

    /**
     * Returns the types or shapes by which a value of [type] is mapped on its own.
     *
     * The result is empty for a scalar, an enum and a wrapper.
     */
    private fun ownTypesOf(
        type: TypeExpression,
        encoding: EntityEncoding,
        commandShape: String?,
    ): List<String> {
        if (type !is TypeExpression.Named) {
            return emptyList()
        }

        return when (val declaration = contract.types.getValue(type.name)) {
            is TypeDecl.Enum -> emptyList()
            is TypeDecl.Value -> if (declaration.wraps == null) listOf(type.name) else emptyList()
            is TypeDecl.Projection -> listOf(type.name)
            is TypeDecl.Entity -> ownEntityTypes(type, effectiveEncoding(type, encoding), commandShape)
            is TypeDecl.Union -> ownUnionTypes(type, encoding, commandShape)
        }
    }

    /** Returns the own-mapping types for the union [type], which acts as an entity when its variants are entities. */
    private fun ownUnionTypes(
        type: TypeExpression.Named,
        encoding: EntityEncoding,
        commandShape: String?,
    ): List<String> =
        if (entityBehind(type) == null) {
            listOf(type.name)
        } else {
            ownEntityTypes(type, effectiveEncoding(type, encoding), commandShape)
        }

    /**
     * Returns the types or shapes by which the entity [type], or a union of entities, is mapped on its own.
     *
     * That is [commandShape] when present, or the entity itself. When the entity can be sent as its identity, the types
     * of that identity come first.
     */
    private fun ownEntityTypes(
        type: TypeExpression.Named,
        encoding: EntityEncoding,
        commandShape: String?,
    ): List<String> {
        val valueType = commandShape ?: type.name
        return when (encoding) {
            EntityEncoding.VALUE -> listOf(valueType)
            EntityEncoding.IDENTITY -> ownIdentityTypes(type)
            EntityEncoding.EITHER -> ownIdentityTypes(type) + valueType
        }
    }

    /**
     * Returns the types by which the identity of [type] is mapped on its own, which are none for a scalar.
     *
     * The identity resolves, because a value without a known form is not checked.
     */
    private fun ownIdentityTypes(type: TypeExpression.Named): List<String> {
        val (identityType, identityEncoding) =
            singleIdentityOf(type).orBug("The identity of '${type.name}' does not resolve")

        return ownTypesOf(identityType, identityEncoding, commandShape = null)
    }

    /** Returns the entity [type], or the first entity variant when [type] is a union. Other types give null. */
    private fun entityBehind(type: TypeExpression.Named): TypeDecl.Entity? {
        val declaration = contract.types.getValue(type.name)
        val candidates = if (declaration is TypeDecl.Union) declaration.variants.values else listOf(type.name)
        return candidates.firstNotNullOfOrNull { contract.types.getValue(it) as? TypeDecl.Entity }
    }

    /**
     * Returns how a value of the entity or union of entities [type] is really sent, given [declared].
     *
     * An identity of more than one property is an object. It needs a mapping of its own with the entity, so it is
     * treated as the entity itself (M3.13, M4.1).
     */
    private fun effectiveEncoding(
        type: TypeExpression.Named,
        declared: EntityEncoding,
    ): EntityEncoding =
        if (declared != EntityEncoding.VALUE && hasCompositeIdentity(type)) {
            EntityEncoding.VALUE
        } else {
            declared
        }

    private fun hasCompositeIdentity(type: TypeExpression.Named): Boolean =
        entityBehind(type).orBug("There is no entity behind '${type.name}'").identity.size > 1

    /**
     * Returns the form of a value of [expression], where an entity is sent with [encoding].
     *
     * The result is null when the form depends on an identity that does not resolve.
     */
    private fun formOf(
        expression: TypeExpression,
        encoding: EntityEncoding,
    ): MappingJsonForm? =
        when (expression) {
            is TypeExpression.Scalar -> scalarForm(expression)
            is TypeExpression.Named -> namedForm(expression, encoding)
            is TypeExpression.ListOf -> formOf(expression.element, encoding)?.let(MappingJsonForm::ListOf)
            is TypeExpression.SetOf -> formOf(expression.element, encoding)?.let(MappingJsonForm::ListOf)
            is TypeExpression.MapOf -> formOf(expression.value, encoding)?.let(MappingJsonForm::MapOf)
        }

    private fun scalarForm(type: TypeExpression.Scalar): MappingJsonForm =
        if (type.name == TypeExpression.Scalar.JSON) {
            MappingJsonForm.Anything
        } else {
            MappingJsonForm.Scalar(type.name)
        }

    private fun namedForm(
        type: TypeExpression.Named,
        encoding: EntityEncoding,
    ): MappingJsonForm? =
        when (val declaration = contract.types.getValue(type.name)) {
            is TypeDecl.Enum -> {
                MappingJsonForm.Enumerated
            }
            is TypeDecl.Value -> {
                val wrapped = declaration.wraps
                if (wrapped == null) {
                    MappingJsonForm.Composite
                } else {
                    formOf(
                        expression = TypeExpression.parse(wrapped).orBug("Invalid type '$wrapped'"),
                        encoding = EntityEncoding.VALUE,
                    )
                }
            }
            is TypeDecl.Entity -> {
                entityForm(type, effectiveEncoding(type, encoding))
            }
            is TypeDecl.Union -> {
                // Its entity variants share one identity type (D2.6); without any, it is an object.
                if (entityBehind(type) == null) {
                    MappingJsonForm.Composite
                } else {
                    entityForm(type, effectiveEncoding(type, encoding))
                }
            }
            else -> {
                MappingJsonForm.Composite
            }
        }

    /** Returns the form of the entity [type], or of a union of entities, when it is sent with [encoding]. */
    private fun entityForm(
        type: TypeExpression.Named,
        encoding: EntityEncoding,
    ): MappingJsonForm? =
        when (encoding) {
            EntityEncoding.VALUE -> MappingJsonForm.Composite
            EntityEncoding.IDENTITY -> identityForm(type)
            EntityEncoding.EITHER -> identityForm(type)?.let { MappingJsonForm.Reference(type.name, it) }
        }

    /**
     * Returns the form of the identity of [type], which consists of one property.
     *
     * An identity of more properties does not get here, because [effectiveEncoding] treats it as the entity. When the
     * identity is itself a reference, its form is that of the identity it refers to, and so on.
     *
     * The result is null when an identity does not resolve, which `RIALTO-P001` reports.
     */
    private fun identityForm(type: TypeExpression.Named): MappingJsonForm? =
        singleIdentityOf(type)?.let { (identityType, identityEncoding) -> formOf(identityType, identityEncoding) }

    /** Returns the type of the only identity property of [type] and how it is sent, or null when it does not resolve. */
    private fun singleIdentityOf(type: TypeExpression.Named): Pair<TypeExpression, EntityEncoding>? {
        val property =
            identities
                .of(type.name)
                .orBug("The type '${type.name}' has no identity")
                .firstNotNullOfOrNull { it.values.singleOrNull() }
                ?: return null

        val encoding =
            if (property.relation == PropertyRelation.REFERENCE) {
                EntityEncoding.IDENTITY
            } else {
                EntityEncoding.VALUE
            }

        return property.typeExpression to encoding
    }
}
