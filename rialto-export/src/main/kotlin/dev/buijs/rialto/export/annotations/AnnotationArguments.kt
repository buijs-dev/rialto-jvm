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

package dev.buijs.rialto.export.annotations

import dev.buijs.rialto.export.constants.ConstantType
import dev.buijs.rialto.export.constants.SourceConstants
import dev.buijs.rialto.export.jvmsource.Expr
import dev.buijs.rialto.export.names.JavaModules
import dev.buijs.rialto.export.names.SourceScope

/**
 * Reads the values of the arguments of Rialto annotations written in [scope].
 *
 * An argument is a literal, a constant of the sources, or an expression of those. [SourceConstants] computes its value.
 *
 * The value must fit the parameter after the conversions of the language, see [ConstantType.assign]. For example: in
 * Java an `Int` parameter also takes a `char`, `byte` or `short`, but in Kotlin it only takes an `Int`.
 *
 * An argument that has no value or does not fit is reported through [invalid]. After that it counts as absent.
 */
internal class AnnotationArguments(
    private val constants: SourceConstants,
    private val scope: SourceScope,
    private val invalid: (String) -> Unit,
) {
    /**
     * Returns the string argument [name], passed by name or by position.
     *
     * Null when the argument is absent, empty or invalid. An empty string is reported when the parameter has no
     * default. When the parameter has a default, an empty string means that default.
     */
    fun text(
        usage: RialtoAnnotation,
        name: String,
    ): String? = text(usage, name, usage.argument(name))

    /**
     * Returns the string value of [expr], which is given as the argument [name] of [usage].
     *
     * Null in the same cases as for the other [text].
     */
    fun text(
        usage: RialtoAnnotation,
        name: String,
        expr: Expr?,
    ): String? {
        if (expr == null) {
            return null
        }

        val passed = Passed(usage, name, expr)
        val text = read(passed, "a string") { it as? String }
        val empty = text?.isEmpty() == true
        if (empty && usage.signature.refusesEmpty(name)) {
            invalid("$passed is empty")
        }

        return text?.takeIf { it.isNotEmpty() }
    }

    /**
     * Returns a count of 0 or more, such as the maximum length in `@Length(maxLength = 80)`.
     *
     * Null when the argument is absent or invalid. The default -1 also gives null, because it means that there is no
     * bound. A value below -1 is reported.
     */
    fun count(
        usage: RialtoAnnotation,
        name: String,
    ): Int? {
        val count =
            read(passed(usage, name), COUNT) { value ->
                int(value)?.takeIf { it >= NO_BOUND }
            }

        return count?.takeIf { it != NO_BOUND }
    }

    /**
     * Returns a whole number of type `Int`, such as the precision of `@Decimal`.
     *
     * Null when the argument is absent or invalid.
     */
    fun whole(
        usage: RialtoAnnotation,
        name: String,
    ): Int? = read(passed(usage, name), "an ${ConstantType.INT.written(scope.isJava)}", ::int)

    /** Checks whether the boolean argument [name] is `true`. An absent or invalid argument counts as false. */
    fun flag(
        usage: RialtoAnnotation,
        name: String,
    ): Boolean = read(passed(usage, name), "true or false") { it as? Boolean } == true

    /**
     * Returns [value] converted to an `Int` by the rules of the language of [scope].
     *
     * Null when the value does not fit.
     */
    private fun int(value: Any): Int? = ConstantType.INT.assign(value, scope.isJava) as Int?

    /**
     * Returns the strings of the array [expr], which holds the members of the vararg [name] of [usage].
     *
     * In Java a single string counts as an array of one, because Java can write it without braces. Kotlin refuses it.
     *
     * Null when [expr] has no value, or when an element is empty or not a string. Each of these mistakes is reported.
     */
    fun texts(
        usage: RialtoAnnotation,
        name: String,
        expr: Expr,
    ): List<String>? {
        val passed = Passed(usage, name, expr)
        val texts =
            read(passed, "an array of strings") { value ->
                when (value) {
                    is String -> listOf(value).takeIf { scope.isJava }
                    is List<*> -> value.filterIsInstance<String>().takeIf { it.size == value.size }
                    else -> null
                }
            }

        if (texts?.contains("") == true) {
            invalid("$passed holds an empty string")
            return null
        }

        return texts
    }

    /**
     * Returns the name of the entry of the Rialto enum [enum] that is given as the argument [name].
     *
     * The source can write the entry in two ways:
     *
     * - `Phase.DECODE`, where `Phase` stands for Rialto's enum and not for a class of the sources.
     * - `DECODE` alone, when an import brings the entry.
     *
     * Null when the argument is absent or is anything else, such as an entry of another enum. This function reports
     * nothing.
     */
    fun entry(
        usage: RialtoAnnotation,
        name: String,
        enum: String,
    ): String? {
        val path = (usage.argument(name) as? Expr.Name)?.path ?: return null
        val qualified = "${JavaModules.RIALTO}.$enum"
        val owner = path.dropLast(1)
        if (owner.isEmpty()) {
            return imported(path.last(), qualified)
        }

        val classes = constants.classes
        val outside = classes.named(owner, scope) == null
        return path.last().takeIf { outside && classes.outside(owner, scope, setOf(qualified)) == qualified }
    }

    /**
     * Returns the entry of the enum [qualified] that an import brings as [name], or null when no import does.
     *
     * The import names the entry, in Kotlin possibly with an alias, or brings all entries of the enum with `*`. In Java
     * only a static import brings an entry.
     */
    private fun imported(
        name: String,
        qualified: String,
    ): String? {
        val imports = scope.file.imports.filter { it.static == scope.isJava }
        val named = imports.firstOrNull { !it.all && it.name == name }
        return when {
            named != null -> named.path.substringAfterLast('.').takeIf { named.path == "$qualified.$it" }
            imports.any { it.all && it.path == qualified } -> name
            else -> null
        }
    }

    /**
     * Returns the class name in a class argument such as `Shipment::class`, as written and split at the dots.
     *
     * Null when the argument is absent. An argument that is not a class literal also gives null, and is reported.
     */
    fun classLiteral(
        usage: RialtoAnnotation,
        name: String,
    ): List<String>? {
        val passed = passed(usage, name) ?: return null
        val literal = passed.expr as? Expr.ClassLiteral
        if (literal == null) {
            invalid("$passed is not a class literal")
        }

        return literal?.path
    }

    /** Returns the argument [name] of [usage], or null when it is absent. */
    private fun passed(
        usage: RialtoAnnotation,
        name: String,
    ): Passed? = usage.argument(name)?.let { Passed(usage, name, it) }

    /**
     * Computes the value of [passed] and converts it with [cast].
     *
     * Null when the argument is absent or invalid. An argument is invalid when it has no value, when [cast] returns
     * null, or when it nests too deeply to compute.
     *
     * An invalid argument is reported. When [cast] returns null, the report names the expected [kind].
     */
    private fun <T> read(
        passed: Passed?,
        kind: String,
        cast: (Any) -> T?,
    ): T? {
        if (passed == null) {
            return null
        }

        val computed =
            try {
                constants.value(passed.expr, scope)
            } catch (_: StackOverflowError) {
                // A value is computed by descending into its expression: reported, not thrown, and not shown whole.
                invalid("${passed.written("…")} nests too deeply to compute")
                return null
            }

        val value = computed.value
        if (value == null) {
            invalid(
                computed.problem?.let { "$passed: $it" } ?: "$passed is not a literal or a constant of the sources",
            )
            return null
        }

        val read = cast(value)
        if (read == null) {
            invalid("$passed is not $kind")
        }

        return read
    }

    /** The argument [name] of [usage], which a finding shows as the source writes it. */
    private class Passed(
        private val usage: RialtoAnnotation,
        private val name: String,
        val expr: Expr,
    ) {
        /** Returns this argument as text, with [value] in the place of its expression. */
        fun written(value: String): String = "@${usage.name}($name = $value)"

        override fun toString(): String = written(expr.text)
    }

    private companion object {
        const val COUNT = "a count: 0 or more, or -1 for no bound"
        const val NO_BOUND = -1
    }
}

/**
 * Returns this string with a lower-case first letter.
 *
 * The result is the default discriminator value of a variant, or the default wire value of a member.
 */
internal fun String.lowerFirst(): String = first().lowercase() + drop(1)
