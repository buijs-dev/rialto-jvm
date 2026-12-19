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

import dev.buijs.rialto.core.api.diagnostics.Location
import dev.buijs.rialto.core.api.index.TypeIndex.EnumForm
import dev.buijs.rialto.core.api.index.TypeIndex.IndexedClass
import dev.buijs.rialto.export.jvmsource.ClassDecl
import dev.buijs.rialto.export.jvmsource.ClassKind
import dev.buijs.rialto.export.jvmsource.Expr
import dev.buijs.rialto.export.jvmsource.Parameter
import dev.buijs.rialto.export.jvmsource.TypeRef

/**
 * Checks an enum in the sealed form and reads its wire values (docs/annotations.md).
 *
 * The sealed form is a `sealed interface` with a nested member per value and, when [extensible], a holder for an
 * unknown value (K2.7). In Kotlin a member is a `data object` and the holder `data class Other(override val wire:
 * String)`; in Java a member is a record without components and the holder `record Other(String wire)`.
 *
 * @param subtypes the classes that implement it directly, as their declarations name it, also outside its body
 */
internal class SealedEnum(
    private val declared: Declared,
    private val extensible: Boolean,
    private val subtypes: List<Declared>,
    /** Whether a type written in a nested class is a `String` that is not null; used for the holder's `wire`. */
    private val isText: (ClassDecl, TypeRef) -> Boolean,
) {
    /** A mistake in the declaration, or in a class that implements it, which may be in another file. */
    data class Mistake(
        val message: String,
        val location: Location,
    )

    private val name = declared.name
    private val line = declared.declaration.line
    private val dialect = declared.dialect
    private val nested = declared.declaration.classes.filterNot { "companion" in it.modifiers }

    /** The nested classes that implement the enum; only those can be its members and its holder. */
    private val implementing = nested.filter { member -> subtypes.any { it.declaration === member } }
    private val members = implementing.filter(::isMember)
    private val holders = implementing.filter(::isHolder)
    private val unsupported = nested - (members + holders).toSet()

    /**
     * The wire value of each member, in order of declaration.
     *
     * That is the string literal its `wire` property overrides, or else its name with a lower-case first letter.
     */
    val wires: List<String> = members.map { wire(it)?.literal ?: it.name.lowerFirst() }

    /** The class of the enum for the type index: per wire value its member, and its holder. */
    fun indexed(): IndexedClass =
        IndexedClass(
            className = declared.located.qualified,
            enum = if (declared.located.isJava) EnumForm.RECORDS else EnumForm.OBJECTS,
            members = wires.zip(members.map { it.name }).toMap(),
            other = holders.singleOrNull()?.name,
        )

    /** Returns every mistake in the declaration and its members; none when it is a valid enum. */
    fun mistakes(): List<Mistake> =
        buildList {
            addAll(this@SealedEnum.unsupported())
            addAll(this@SealedEnum.outsideTheBody())
            addAll(this@SealedEnum.memberMistakes())
            addAll(this@SealedEnum.holderMistakes())
        }

    /** Returns the hint for each mistake: the form the declaration should take. */
    fun hint(): String {
        val other = if (extensible) ", and " + dialect.implementing(dialect.other, name) else ""
        return "An enum in the sealed form: " + dialect.memberExample(name) + other
    }

    /** Whether [nested] is a member: an `object` (`data` or not), or a record without components. */
    private fun isMember(nested: ClassDecl): Boolean {
        val emptyRecord = nested.kind == ClassKind.RECORD && nested.constructor == NO_COMPONENTS
        return nested.kind == ClassKind.OBJECT || emptyRecord
    }

    /** Whether [nested] is a holder of an unknown value: a `data class`, or a record with components. */
    private fun isHolder(nested: ClassDecl): Boolean {
        val dataClass = nested.kind == ClassKind.CLASS && "data" in nested.modifiers
        val record = nested.kind == ClassKind.RECORD && nested.constructor != NO_COMPONENTS
        return dataClass || record
    }

    /**
     * The `wire` property a member declares.
     *
     * @property literal its value when that is a string literal; null when it is anything else
     */
    private class Wire(
        val literal: String?,
    )

    private fun wire(member: ClassDecl): Wire? =
        member.properties
            .firstOrNull { it.name == WIRE }
            ?.let { Wire((it.initializer as? Expr.Literal)?.value as? String) }

    private fun unsupported(): List<Mistake> =
        unsupported.map {
            mistake(
                message =
                    "$name.${it.name}: only ${dialect.members} that implement $name belong in the body of an enum",
                line = it.line,
            )
        }

    private fun outsideTheBody(): List<Mistake> =
        subtypes
            .filter { other -> nested.none { it === other.declaration } }
            .map { other ->
                Mistake(
                    message = "${other.name} implements $name outside its body; nest the members in it",
                    location = other.location,
                )
            }

    private fun memberMistakes(): List<Mistake> {
        val mistakes = mutableListOf<Mistake>()
        if (members.isEmpty()) {
            mistakes +=
                mistake(
                    message = "@Enumeration on $name needs at least one ${dialect.member} member",
                    line = line,
                )
        }

        members.filter { wire(it)?.let { wire -> wire.literal == null } == true }.forEach {
            mistakes += mistake(message = "$name.${it.name}: wire is not a string literal", line = it.line)
        }

        members
            .zip(wires)
            .groupBy({ it.second }, { it.first.name })
            .filterValues { it.size > 1 }
            .forEach { (wire, names) ->
                mistakes +=
                    mistake(
                        message = "$name: ${names.joinToString(" and ")} have the same wire value '$wire'",
                        line = line,
                    )
            }

        return mistakes
    }

    private fun holderMistakes(): List<Mistake> =
        when {
            !extensible -> {
                holders.map {
                    mistake(
                        message =
                            "$name.${it.name}: a ${dialect.holder} holds an unknown value, which only " +
                                "@Enumeration(extensible = true) allows",
                        line = it.line,
                    )
                }
            }
            holders.isEmpty() -> {
                listOf(
                    mistake(
                        message =
                            "@Enumeration(extensible = true) on $name needs ${dialect.other} for an unknown value",
                        line = line,
                    ),
                )
            }
            holders.size > 1 -> {
                listOf(
                    mistake(
                        message = "$name: exactly one ${dialect.holder}, Other, holds an unknown value",
                        line = holders[1].line,
                    ),
                )
            }
            else -> {
                otherMistakes(holders.single())
            }
        }

    private fun otherMistakes(holder: ClassDecl): List<Mistake> {
        val mistakes = mutableListOf<Mistake>()
        if (holder.name != OTHER) {
            mistakes +=
                mistake(
                    message = "$name.${holder.name}: the ${dialect.holder} for an unknown value is named Other",
                    line = holder.line,
                )
        }

        val wire = holder.constructor?.singleOrNull()
        val holdsWire = wire?.name == WIRE && isText(holder, wire.type)
        if (!holdsWire) {
            mistakes += mistake(message = "$name.${holder.name}: needs exactly one ${dialect.wire}", line = holder.line)
        }

        return mistakes
    }

    /** Returns a mistake at [line] of the file of the declaration. */
    private fun mistake(
        message: String,
        line: Int,
    ): Mistake = Mistake(message, Location(declared.file.path, line))

    private companion object {
        const val OTHER = "Other"
        const val WIRE = "wire"
        val NO_COMPONENTS = emptyList<Parameter>()
    }
}

/**
 * Whether [type], written in the class [holder], is a `String` that is not null.
 *
 * The name counts by the class it stands for there, so also through an import alias, and not when a class of the
 * sources has the name.
 */
internal fun Classes.isText(
    holder: ClassDecl,
    type: TypeRef,
): Boolean {
    val scope = of(holder).inside
    val path = type.name.split('.')
    if (type.nullable || named(path, scope) != null) {
        return false
    }

    return outside(path, scope) == scope.dialect.text
}

/** Whether this is a `sealed interface`, the sealed form of an enum. */
internal fun Declared.isSealedInterface(): Boolean =
    declaration.kind == ClassKind.INTERFACE && "sealed" in declaration.modifiers
