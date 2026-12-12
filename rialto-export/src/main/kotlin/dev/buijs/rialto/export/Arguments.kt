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

import dev.buijs.rialto.export.jvmsource.Expr

/**
 * Reads the values of the arguments of Rialto annotations written in [scope].
 *
 * An argument is a literal, a constant of the sources or an expression of those, computed by [Constants]. An argument
 * without such a value, or with a value its parameter does not take after the conversions of its language
 * ([ConstantType.assign]), is reported through [invalid] and read as absent. For example, an `Int` parameter takes a
 * `char`, `byte` or `short` too in Java, but only an `Int` in Kotlin.
 */
internal class Arguments(
    private val constants: Constants,
    private val scope: Scope,
    private val invalid: (String) -> Unit,
) {
    /**
     * Returns the string argument [name], passed by name or at its position; null when absent, empty or invalid.
     *
     * An empty string is reported for a parameter without a default, as it has no value; for one with a default it
     * means the default.
     */
    fun text(
        usage: RialtoAnnotation,
        name: String,
    ): String? = text(usage, name, usage.argument(name))

    /** Returns the string value of [expr], given as the argument [name] of [usage], as the other [text] reads it. */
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
     * Returns a count, such as `@Length(maxLength = 80)`: 0 or more.
     *
     * Null when absent, invalid or -1, the default, which means no bound. A value below -1 is reported.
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

    /** Returns a whole number, an `Int`, such as the precision of `@Decimal`; null when absent or invalid. */
    fun whole(
        usage: RialtoAnnotation,
        name: String,
    ): Int? = read(passed(usage, name), "an ${ConstantType.INT.written(scope.isJava)}", ::int)

    /** Whether the boolean argument [name] is `true`; false when absent or invalid. */
    fun flag(
        usage: RialtoAnnotation,
        name: String,
    ): Boolean = read(passed(usage, name), "true or false") { it as? Boolean } == true

    /** Returns [value] as an `Int` parameter takes it in the language of [scope]; null when it does not. */
    private fun int(value: Any): Int? = ConstantType.INT.assign(value, scope.isJava) as Int?

    /**
     * Returns the strings of the array [expr], the members of the vararg [name] of [usage].
     *
     * Null, and reported, when an element is no string or is empty, as an empty string is no member. A single string
     * counts as an array of one, as Java writes it without braces.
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
                    is String -> listOf(value)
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
     * Returns the name of the entry of the Rialto enum [enum] given as the argument [name].
     *
     * The entry is written as `Phase.DECODE`, where `Phase` resolves through the imports to Rialto's enum and to no
     * class of the sources, or as `DECODE` alone, where an import brings the entry. Null when absent or anything else,
     * such as an entry of another enum; nothing is reported here.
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
     * Returns the entry of the enum [qualified] that an import brings as [name]; null when none does.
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
     * Returns a class argument such as `Shipment::class` as the name of the class, as written.
     *
     * Null when absent, or when it is no class literal, which is reported.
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

    /** Returns the argument [name] of [usage]; null when absent. */
    private fun passed(
        usage: RialtoAnnotation,
        name: String,
    ): Passed? = usage.argument(name)?.let { Passed(usage, name, it) }

    /**
     * Computes the value of [passed] and casts it with [cast]; null when absent or invalid.
     *
     * An argument without a value, or one that [cast] does not take, is reported, with [kind] naming what was expected.
     * One that nests too deeply to compute is reported too, rather than thrown.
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

    /** The argument [name] of [usage] with its value [expr], which a finding shows as in the source. */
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
 * That is the default discriminator value of a variant, or the default wire value of a member.
 */
internal fun String.lowerFirst(): String = first().lowercase() + drop(1)
