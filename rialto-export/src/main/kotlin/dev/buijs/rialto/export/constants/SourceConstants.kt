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

package dev.buijs.rialto.export.constants

import dev.buijs.rialto.export.jvmsource.ClassKind
import dev.buijs.rialto.export.jvmsource.Expr
import dev.buijs.rialto.export.jvmsource.PropertyDecl
import dev.buijs.rialto.export.jvmsource.SourceFile
import dev.buijs.rialto.export.jvmsource.TypeRef
import dev.buijs.rialto.export.names.SourceClass
import dev.buijs.rialto.export.names.SourceClasses
import dev.buijs.rialto.export.names.SourceScope

/**
 * Computes the values of annotation arguments as the compiler would.
 *
 * **Arguments.** An argument is a literal, a constant of the sources, or an expression that combines those with `+`,
 * `-`, `*`, `/` or `%`.
 *
 * **Constants.** A constant has a [ConstantType]. In Kotlin it is a `const val` at the top level or in an object or
 * companion. In Java it is a field that is `static final` or belongs to an interface.
 *
 * **Arithmetic.** A value has the type that its language gives it, and is computed with the arithmetic of the JVM in
 * that type. For example: an `Int` can overflow, `7 / 2` is `3`, and `0.1 + 0.2` is `0.30000000000000004`. A `Double`
 * in a string is written as Java writes it, such as `1.0`.
 *
 * **Java.** Java promotes a `char`, `byte` or `short` to `int`. It converts the value of a field to the declared type,
 * so `char C = 65` is `'A'`.
 *
 * **Kotlin.** Kotlin can add an `Int` to a `Char`. It takes a sign before an integer literal as part of the literal, so
 * `-2147483648` is an `Int`.
 *
 * **No value.** An expression that the compiler cannot compute has no value here either. [Value.problem] gives the
 * reason when it is known, such as a whole number divided by 0.
 *
 * **Names.** A name is found where the compiler finds it from its [SourceScope] (docs/annotations.md). A qualified name
 * such as `Limits.MAX` finds its class in the same way. The value of a constant is computed in the scope of that
 * constant.
 *
 * Kotlin looks for a constant in this order:
 *
 * 1. In the classes and objects around the name, innermost first. This includes the companions of those classes and of
 *    their superclasses.
 * 2. In the imports by name.
 * 3. At the top level of the same package.
 * 4. In the imports with `*`.
 *
 * Java looks for a constant in this order:
 *
 * 1. In the classes around the name, innermost first. This includes the fields that they inherit.
 * 2. In the static imports by name.
 * 3. In the static imports with `*`.
 *
 * In both languages, a constant that the name cannot see is passed over, and the search goes on ([SourceScope.sees]).
 */
internal class SourceConstants(
    files: List<SourceFile>,
    val classes: SourceClasses,
) {
    /**
     * A constant of the sources.
     *
     * @property initializer the expression that gives its value
     * @property scope the scope in which it is declared and its initializer is computed
     * @property qualified its name with its package and class, as a finding shows it
     * @property modifiers its own modifiers, with `private` for a constant of a `private` companion
     */
    private class Constant(
        val property: PropertyDecl,
        val initializer: Expr,
        val scope: SourceScope,
        val qualified: String,
        val modifiers: Set<String> = property.modifiers,
    ) {
        val name: String
            get() = property.name
    }

    /**
     * The value of an expression, or the reason why it has none.
     *
     * @property value the value of a [ConstantType], a [List] for an array, or null when there is no value
     * @property problem the reason why there is no value, or null when there is a value or the reason is unknown
     */
    class Value(
        val value: Any?,
        val problem: String?,
    )

    /**
     * The constants that each class declares itself.
     *
     * A Java class has its constant fields. In Kotlin only an object has constants, and a companion is an object too.
     *
     * A constant of a companion is named after the class around the companion, such as `q.Order.MAX`, because Kotlin
     * code writes it that way.
     */
    private val own: Map<SourceClass, List<Constant>> =
        classes.all.associateWith { located ->
            val holds = located.isJava || located.declaration.kind == ClassKind.OBJECT
            val companion = "companion" in located.declaration.modifiers
            val owner = if (companion) located.qualified.substringBeforeLast('.') else located.qualified
            val hidden = if (companion) located.declaration.modifiers.filter { it == "private" } else emptyList()

            located.declaration.properties.filter { holds }.mapNotNull { property ->
                constantValue(property)?.let {
                    Constant(
                        property = property,
                        initializer = it,
                        scope = located.inside,
                        qualified = "$owner.${property.name}",
                        modifiers = property.modifiers + hidden,
                    )
                }
            }
        }

    /** The constants at the top level of each package, which only Kotlin declares. */
    private val topLevel: Map<String, List<Constant>> =
        files
            .flatMap { file ->
                val prefix = file.packageName.ifEmpty { null }
                file.properties.mapNotNull { property ->
                    constantValue(property)?.let {
                        Constant(
                            property = property,
                            initializer = it,
                            scope = SourceScope(file, emptyList()),
                            qualified = listOfNotNull(prefix, property.name).joinToString("."),
                        )
                    }
                }
            }.groupBy { it.qualified.substringBeforeLast('.', "") }

    private val all = own.values.flatten() + topLevel.values.flatten()

    /** Computes the value of [expr], written in [scope]. */
    fun value(
        expr: Expr,
        scope: SourceScope,
    ): Value {
        val evaluation = Evaluation()
        val value = evaluation.evaluate(expr, scope)
        return Value(value, evaluation.problem)
    }

    /**
     * One computation of a value.
     *
     * It remembers which constants it is computing, so that a cycle ends. [problem] holds the first problem it meets.
     */
    private inner class Evaluation {
        private val visiting = linkedSetOf<Constant>()
        var problem: String? = null

        fun evaluate(
            expr: Expr,
            scope: SourceScope,
        ): Any? =
            when (expr) {
                is Expr.Literal -> expr.value
                is Expr.Template -> expr.parts.map { text(evaluate(it, scope)) ?: return null }.joinToString("")
                is Expr.Name -> constant(expr, scope)
                is Expr.Array -> expr.items.map { evaluate(it, scope) ?: return null }
                is Expr.Unary -> unary(expr, scope)
                is Expr.Binary -> binary(expr, scope)
                is Expr.ClassLiteral, is Expr.Other -> null
            }

        /**
         * Returns the value of the constant that [name] names in [scope].
         *
         * Null when the name finds no constant or more than one. Also null when the constant refers to itself, and then
         * no problem is recorded.
         */
        private fun constant(
            name: Expr.Name,
            scope: SourceScope,
        ): Any? {
            val found = find(name.path, scope)
            val constant = found.singleOrNull()
            if (constant == null) {
                report(name.text, found)
                return null
            }

            if (!visiting.add(constant)) {
                return null
            }

            val value = evaluate(constant.initializer, constant.scope)
            visiting.remove(constant)
            return value?.let { declared(constant, it) }
        }

        /**
         * Returns [value] converted to the type that [constant] declares, as its compiler converts it.
         *
         * A Kotlin constant without a declared type has the type of its value.
         *
         * Null when the declared type is not a [ConstantType], such as `Integer` or an array. Also null when the
         * declared type cannot hold the value. Both problems are recorded.
         */
        private fun declared(
            constant: Constant,
            value: Any,
        ): Any? {
            val written = constant.property.type
            val java = constant.scope.isJava
            val type = if (written == null) ConstantType.of(value) else constantType(written, constant.scope)
            val assigned = type?.assign(value, java)
            when {
                type == null -> {
                    fail("${constant.qualified} is no constant: a constant is of a primitive type or String")
                }
                assigned == null -> {
                    fail(
                        "${constant.qualified} is declared ${type.written(java)}, which does not hold " +
                            describe(value, java),
                    )
                }
            }

            return assigned
        }

        /**
         * Returns the value of `-x` or `+x` for a number, and in Java also for a `char`.
         *
         * A `byte`, `short` or `char` becomes an `int`. In Kotlin a sign before an integer literal is part of the
         * literal, see [integerLiteral].
         */
        private fun unary(
            expr: Expr.Unary,
            scope: SourceScope,
        ): Any? {
            val java = scope.isJava
            if (!java) {
                integerLiteral(expr)?.let { return integer(it) }
            }

            val operand = evaluate(expr.operand, scope) ?: return null
            val type = numeric(operand, java) ?: return undefined(expr, scope)
            val number = type.convert(operand)
            return if (expr.operator == "-") type.convert(type.negate(number)) else number
        }

        /**
         * Returns the value of a binary operator.
         *
         * The operands decide how the value is computed:
         *
         * - A string on the left makes a [concatenation]. In Java a string on the right does too, as in `1 + "a"`.
         * - A Kotlin `Char` on the left is computed by [character].
         * - Anything else is computed by [arithmetic], which takes a Java `char` as a number.
         */
        private fun binary(
            expr: Expr.Binary,
            scope: SourceScope,
        ): Any? {
            // Both sides first: the problem of the left one is the one that is reported.
            val left = evaluate(expr.left, scope)
            val right = evaluate(expr.right, scope)
            if (left == null || right == null) {
                return null
            }

            val javaText = scope.isJava && right is String
            val value =
                when {
                    left is String || javaText -> concatenation(expr.operator, left, right)
                    left is Char && !scope.isJava -> character(expr.operator, left, right)
                    else -> return arithmetic(expr, left, right, scope)
                }

            return value ?: undefined(expr, scope)
        }

        /**
         * Returns the result of the operator of [expr] on the numbers [left] and [right].
         *
         * The result is computed in the larger of their types, and at least in `Int`. A whole number divided by 0 has
         * no value.
         */
        private fun arithmetic(
            expr: Expr.Binary,
            left: Any,
            right: Any,
            scope: SourceScope,
        ): Any? {
            val a = numeric(left, scope.isJava) ?: return undefined(expr, scope)
            val b = numeric(right, scope.isJava) ?: return undefined(expr, scope)
            val type = maxOf(a, b)
            val divisor = type.convert(right)
            val divides = type.integral && expr.operator in DIVISIONS
            if (divides && divisor.toLong() == 0L) {
                return fail("${expr.text} divides by zero")
            }

            return type.convert(type.apply(expr.operator, type.convert(left), divisor))
        }

        /** Records that the operator of [expr] does not apply to its operands, and returns null. */
        private fun undefined(
            expr: Expr,
            scope: SourceScope,
        ): Any? = fail("${scope.dialect.language} computes no value of ${expr.text}")

        /**
         * Records [problem] as the reason why the value is absent, and always returns null.
         *
         * If an earlier problem was recorded, that one is kept. Inside the value of another constant, the problem also
         * names that constant.
         */
        private fun fail(problem: String): Any? {
            val within = visiting.lastOrNull()?.let { " (in the value of ${it.qualified})" }.orEmpty()
            this.problem = this.problem ?: (problem + within)
            return null
        }

        /**
         * Records why the name [text] does not find exactly one constant, when the sources show the reason.
         *
         * There are three reasons:
         *
         * - The name finds several different constants.
         * - The name finds one constant that is declared more than once.
         * - The sources declare a constant with this name, but it is not in scope here.
         *
         * A name that the sources do not declare at all records nothing.
         */
        private fun report(
            text: String,
            found: List<Constant>,
        ) {
            val names = found.map { it.qualified }.distinct()
            val declared = all.map { it.qualified }.filter { it == text || it.endsWith(".$text") }.distinct()
            val elsewhere = declared.joinToString(AND)
            val problem =
                when {
                    names.size > 1 -> "$text is ambiguous: ${names.joinToString(AND)}"
                    names.isNotEmpty() -> "$text is declared more than once, as ${names.single()}"
                    declared.isNotEmpty() -> "$text is not in scope, though the sources declare $elsewhere"
                    else -> return
                }

            fail(problem)
        }
    }

    /**
     * Returns the constants that [path] names in [scope], as the compiler of its language finds them.
     *
     * More than one constant means that the name is ambiguous.
     */
    private fun find(
        path: List<String>,
        scope: SourceScope,
    ): List<Constant> {
        val name = path.last()
        if (path.size > 1) {
            return qualified(path.dropLast(1), name, scope)
        }

        val levels = if (scope.isJava) javaLevels(name, scope) else kotlinLevels(name, scope)
        return levels.map { it().distinct() }.firstOrNull { it.isNotEmpty() }.orEmpty()
    }

    /**
     * Returns the constants that a qualified name such as `Limits.MAX` or `q.Limits.MAX` finds.
     *
     * Such a constant belongs to a class, or in Kotlin possibly to the top level of a package.
     */
    private fun qualified(
        owner: List<String>,
        name: String,
        scope: SourceScope,
    ): List<Constant> {
        val located = classes.find(owner, scope)
        return when {
            located == null && scope.isJava -> emptyList()
            located == null -> topLevel[owner.joinToString(".")].named(name).seenFrom(scope)
            scope.isJava -> javaMember(located, name, scope)
            else -> statics(located).named(name)
        }
    }

    private fun kotlinLevels(
        name: String,
        scope: SourceScope,
    ): Sequence<() -> List<Constant>> {
        val imports = scope.file.imports
        val single = imports.filter { !it.all && it.name == name }.map { it.path }
        val onDemand = imports.filter { it.all }.map { it.path }
        val inClasses =
            scope.classes
                .asReversed()
                .asSequence()
                .map { { kotlinMember(classes.of(it), name, scope) } }
        val inImports =
            sequenceOf(
                { single.flatMap(::kotlinImport) },
                { topLevel[scope.file.packageName].named(name) },
                { onDemand.flatMap { topLevel[it].named(name) + javaStatics(classes.qualified(it)).named(name) } },
            )
        return inClasses + inImports.map { found -> { found().seenFrom(scope) } }
    }

    /**
     * Returns the places where Java looks for the field [name], in order.
     *
     * Java first looks in the classes around the name. After those, only an `import static` brings a field. An import
     * by name goes before an import with `*`.
     */
    private fun javaLevels(
        name: String,
        scope: SourceScope,
    ): Sequence<() -> List<Constant>> {
        val imports = scope.file.imports.filter { it.static }
        val single = imports.filter { !it.all && it.name == name }.map { it.path.substringBeforeLast('.') }
        val onDemand = imports.filter { it.all }.map { it.path }
        val inClasses =
            scope.classes
                .asReversed()
                .asSequence()
                .map { { javaMember(classes.of(it), name, scope) } }
        return inClasses + sequenceOf({ javaMembers(single, name, scope) }, { javaMembers(onDemand, name, scope) })
    }

    /**
     * Returns the field [name] of each class of [owners], given by qualified names, as far as [scope] sees it.
     *
     * A class the sources do not declare has none.
     */
    private fun javaMembers(
        owners: List<String>,
        name: String,
        scope: SourceScope,
    ): List<Constant> = owners.mapNotNull(classes::qualified).flatMap { javaMember(it, name, scope) }.seenFrom(scope)

    /**
     * Returns the constant [name] that the body of [located] has for a name in [scope] in Kotlin.
     *
     * The constant belongs to the companion of [located], or to [located] itself when it is an object. Otherwise it
     * comes from the nearest superclass that has it. The companion of an interface is not inherited.
     */
    private fun kotlinMember(
        located: SourceClass,
        name: String,
        scope: SourceScope,
    ): List<Constant> =
        classes
            .lineage(located, java = false)
            .asSequence()
            .map { statics(it).named(name).seenFrom(scope, inherited = it !== located) }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()

    /**
     * Returns the field [name] of [located] in Java.
     *
     * A field that [located] declares itself goes first. Otherwise the result holds the fields that it inherits from
     * its supertypes, as far as [scope] sees them. The name is ambiguous when different supertypes each bring one.
     */
    private fun javaMember(
        located: SourceClass,
        name: String,
        scope: SourceScope,
        visited: MutableSet<SourceClass> = mutableSetOf(),
    ): List<Constant> {
        val inherited = visited.isNotEmpty()
        if (!visited.add(located)) {
            return emptyList()
        }

        val own = statics(located).named(name)
        val seen = if (inherited) own.seenFrom(scope, inherited = true) else own
        return seen.ifEmpty {
            classes.supertypes(located).flatMap { javaMember(it, name, scope, visited) }.distinct()
        }
    }

    /**
     * Returns the constants that a Kotlin import such as `import q.Limits.MAX` or `import q.MAX` brings.
     *
     * Such a constant belongs to an object, to a Java class or to the top level of a package. A constant of a companion
     * is only imported through the name of the companion, as in `q.Limits.Companion.MAX`.
     */
    private fun kotlinImport(path: String): List<Constant> {
        val name = path.substringAfterLast('.')
        val owner = path.substringBeforeLast('.', "")
        val located = classes.qualified(owner) ?: return topLevel[owner].named(name)
        val importable = located.isJava || located.declaration.kind == ClassKind.OBJECT
        return own.getValue(located).takeIf { importable }.named(name)
    }

    /**
     * Returns the constants of [located] that Kotlin imports with `*`.
     *
     * Only a Java class has them. For a Kotlin class or object the list is empty.
     */
    private fun javaStatics(located: SourceClass?): List<Constant> =
        located?.takeIf { it.isJava }?.let(own::getValue).orEmpty()

    /** Returns the constants that a qualified name finds in [located], including those of its companion. */
    private fun statics(located: SourceClass): List<Constant> =
        own.getValue(located) + located.companion?.let { own.getValue(classes.of(it)) }.orEmpty()

    private fun List<Constant>?.named(name: String): List<Constant> = orEmpty().filter { it.name == name }

    /** Returns the constants that a name in [scope] sees, see [SourceScope.sees]. */
    private fun List<Constant>.seenFrom(
        scope: SourceScope,
        inherited: Boolean = false,
    ): List<Constant> = filter { scope.sees(it.modifiers, it.scope, inherited) }

    /**
     * Returns the initializer of [property], or null when it is not a constant with a value.
     *
     * The Java parser also marks a constant field with `const`.
     */
    private fun constantValue(property: PropertyDecl): Expr? =
        property.initializer?.takeIf { "const" in property.modifiers }

    /**
     * Returns the constant type that [type] names in [scope], as the imports of its file find it.
     *
     * The result is a primitive type or `String`. Null for any other type, such as a class of the sources, `Integer` or
     * an array.
     */
    private fun constantType(
        type: TypeRef,
        scope: SourceScope,
    ): ConstantType? {
        val path = type.name.split('.')
        if (classes.named(path, scope) != null) {
            return null
        }

        val types = scope.dialect.constantTypes
        return types[classes.outside(path, scope, types.keys)]
    }

    /**
     * Returns the value of an integer literal without `L`, including any signs before it.
     *
     * Null for any other expression.
     *
     * Kotlin takes the sign as part of the literal and chooses the type by the value. So `-2147483648` is an `Int`, but
     * `-(-2147483648)` is a `Long`.
     */
    private fun integerLiteral(expr: Expr): Long? =
        when (expr) {
            is Expr.Literal -> {
                if (expr.text.endsWith('L')) {
                    null
                } else {
                    (expr.value as? Int)?.toLong()
                        ?: expr.value as? Long
                }
            }
            is Expr.Unary -> {
                integerLiteral(expr.operand)?.let { if (expr.operator == "-") -it else it }
            }
            else -> {
                null
            }
        }

    /** Returns [value] as an [Int] when it fits, or as a [Long] otherwise. */
    private fun integer(value: Long): Number = if (value.toInt().toLong() == value) value.toInt() else value

    /**
     * Returns the type in which arithmetic with [value] is computed.
     *
     * Null when [value] is not a number. In Java a `char` counts as a number.
     */
    private fun numeric(
        value: Any,
        java: Boolean,
    ): Numeric? {
        val type = ConstantType.of(value)
        return if (type == ConstantType.CHAR && !java) null else NUMERIC[type]
    }

    /**
     * Returns [left] and [right] joined into one text.
     *
     * Null when [operator] is not `+`, or when one of the two is an array, which has no text.
     */
    private fun concatenation(
        operator: String,
        left: Any,
        right: Any,
    ): String? {
        val first = text(left) ?: return null
        val second = text(right) ?: return null
        return "$first$second".takeIf { operator == "+" }
    }

    /**
     * Returns the result of [operator] on a Kotlin `Char`.
     *
     * Kotlin can add an `Int` to a `Char`, and can subtract an `Int` or a `Char` from it. Null for anything else.
     */
    private fun character(
        operator: String,
        left: Char,
        right: Any,
    ): Any? =
        when {
            right is Int && operator == "+" -> left + right
            right is Int && operator == "-" -> left - right
            right is Char && operator == "-" -> left - right
            else -> null
        }

    /** Returns [value] with its type as a finding shows it, such as `the Long 2` or `an array`. */
    private fun describe(
        value: Any,
        java: Boolean,
    ): String = ConstantType.of(value)?.let { "the ${it.written(java)} ${text(value)}" } ?: "an array"

    /**
     * Returns the text of [value] inside a string, which is the same in Kotlin and Java.
     *
     * Null for an array, which has no text.
     */
    private fun text(value: Any?): String? = value?.takeUnless { it is List<*> }?.toString()

    /**
     * The types in which arithmetic is computed, smallest first.
     *
     * Two operands are converted to the larger of their types. Whole types compute in [Long] and floating-point types
     * in [Double]. After that, [convert] converts the result to the type as the JVM does.
     *
     * For a [Float] this gives the same result as arithmetic in `float`, because a `double` has more than twice the
     * precision.
     */
    private enum class Numeric(
        val integral: Boolean,
        private val to: (Number) -> Number,
    ) {
        INT(true, Number::toInt),
        LONG(true, Number::toLong),
        FLOAT(false, Number::toFloat),
        DOUBLE(false, Number::toDouble),
        ;

        /** Returns [value], a number or a `char`, as this type. */
        fun convert(value: Any): Number = to((value as? Char)?.code ?: value as Number)

        fun negate(number: Number): Number = if (integral) -number.toLong() else -number.toDouble()

        fun apply(
            operator: String,
            a: Number,
            b: Number,
        ): Number =
            if (integral) {
                WHOLE.getValue(operator)(a.toLong(), b.toLong())
            } else {
                FRACTION.getValue(operator)(a.toDouble(), b.toDouble())
            }
    }

    private companion object {
        const val AND = " and "
        val DIVISIONS = setOf("/", "%")

        /** The arithmetic type of each numeric constant type. */
        private val NUMERIC =
            mapOf(
                ConstantType.BYTE to Numeric.INT,
                ConstantType.SHORT to Numeric.INT,
                ConstantType.CHAR to Numeric.INT,
                ConstantType.INT to Numeric.INT,
                ConstantType.LONG to Numeric.LONG,
                ConstantType.FLOAT to Numeric.FLOAT,
                ConstantType.DOUBLE to Numeric.DOUBLE,
            )

        /**
         * The operators on whole numbers, computed as `long`.
         *
         * Overflow wraps around when the result is converted to its own type.
         */
        val WHOLE: Map<String, (Long, Long) -> Long> =
            mapOf("+" to Long::plus, "-" to Long::minus, "*" to Long::times, "/" to Long::div, "%" to Long::rem)

        /** The operators on floating-point numbers, computed as `double`. */
        val FRACTION: Map<String, (Double, Double) -> Double> =
            mapOf(
                "+" to Double::plus,
                "-" to Double::minus,
                "*" to Double::times,
                "/" to Double::div,
                "%" to Double::rem,
            )
    }
}
