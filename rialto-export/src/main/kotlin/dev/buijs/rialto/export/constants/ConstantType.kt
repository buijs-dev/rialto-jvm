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

/**
 * The types that a constant can have.
 *
 * They are the types of a Kotlin `const val`, of a constant field in Java and of an annotation argument.
 *
 * A value is always an instance of the Kotlin class for its type. For example: a value of the Java type `int` is an
 * [Int], just like a value of the Kotlin type `Int`.
 *
 * @property kotlin the qualified name of the type in Kotlin
 * @property java the name of the type in Java, which is a keyword for a primitive type and a qualified name for
 *   `String`
 * @property type the class of the values
 * @property convert converts a number to a value of this type
 * @property holds the `Int` values that a `byte`, `short` or `char` can hold, which is empty for the other types
 */
internal enum class ConstantType(
    val kotlin: String,
    val java: String,
    private val type: Class<*>,
    private val convert: (Number) -> Any = { it },
    private val holds: IntRange = IntRange.EMPTY,
) {
    BYTE(
        kotlin = "kotlin.Byte",
        java = "byte",
        type = Byte::class.javaObjectType,
        convert = { it.toInt().toByte() },
        holds = Byte.MIN_VALUE..Byte.MAX_VALUE,
    ),
    SHORT(
        kotlin = "kotlin.Short",
        java = "short",
        type = Short::class.javaObjectType,
        convert = { it.toInt().toShort() },
        holds = Short.MIN_VALUE..Short.MAX_VALUE,
    ),
    CHAR(
        kotlin = "kotlin.Char",
        java = "char",
        type = Char::class.javaObjectType,
        convert = { it.toInt().toChar() },
        holds = Char.MIN_VALUE.code..Char.MAX_VALUE.code,
    ),
    INT(
        kotlin = "kotlin.Int",
        java = "int",
        type = Int::class.javaObjectType,
        convert = Number::toInt,
    ),
    LONG(
        kotlin = "kotlin.Long",
        java = "long",
        type = Long::class.javaObjectType,
        convert = Number::toLong,
    ),
    FLOAT(
        kotlin = "kotlin.Float",
        java = "float",
        type = Float::class.javaObjectType,
        convert = Number::toFloat,
    ),
    DOUBLE(
        kotlin = "kotlin.Double",
        java = "double",
        type = Double::class.javaObjectType,
        convert = Number::toDouble,
    ),
    BOOLEAN(
        kotlin = "kotlin.Boolean",
        java = "boolean",
        type = Boolean::class.javaObjectType,
    ),
    STRING(
        kotlin = "kotlin.String",
        java = "java.lang.String",
        type = String::class.java,
    ),
    ;

    /** Returns the simple name of this type, such as `Int`, or `int` when [java] is true. */
    fun written(java: Boolean): String = (if (java) this.java else kotlin).substringAfterLast('.')

    /**
     * Returns [value] converted to this type as the compiler converts a constant, or null when it does not fit.
     *
     * A value that already has this type stays as it is. The other conversions depend on the language:
     *
     * - Java widens a value to a larger type, including a `char` to an `int`. It also narrows a `byte`, `short`, `char`
     *   or `int` to a `byte`, `short` or `char` that can hold the value.
     * - Kotlin widens an `Int` to a `Long`. It also narrows an `Int` to a `Byte` or `Short` that can hold the value, as
     *   it does for an integer literal.
     */
    fun assign(
        value: Any,
        java: Boolean,
    ): Any? {
        val from = of(value) ?: return null
        val rules = if (java) JAVA else KOTLIN
        val number = (value as? Char)?.code ?: value as? Number ?: 0
        val narrows = from in rules.narrowFrom && this in rules.narrowTo
        return when {
            from == this -> value
            this in rules.widen[from].orEmpty() -> convert(number)
            narrows && number.toInt() in holds -> convert(number)
            else -> null
        }
    }

    /**
     * The conversions that a language applies to a constant of another type.
     *
     * @property widen the larger types that each type converts to
     * @property narrowFrom the types whose values may be narrowed to a smaller type that can hold them
     * @property narrowTo the types that such a value may be narrowed to
     */
    private class Rules(
        val widen: Map<ConstantType, Set<ConstantType>>,
        val narrowFrom: Set<ConstantType>,
        val narrowTo: Set<ConstantType>,
    )

    companion object {
        /** Returns the type of [value], or null when no constant has such a value, for example an array. */
        fun of(value: Any): ConstantType? = entries.firstOrNull { it.type == value.javaClass }

        private val JAVA =
            Rules(
                widen =
                    mapOf(
                        BYTE to setOf(SHORT, INT, LONG, FLOAT, DOUBLE),
                        SHORT to setOf(INT, LONG, FLOAT, DOUBLE),
                        CHAR to setOf(INT, LONG, FLOAT, DOUBLE),
                        INT to setOf(LONG, FLOAT, DOUBLE),
                        LONG to setOf(FLOAT, DOUBLE),
                        FLOAT to setOf(DOUBLE),
                    ),
                narrowFrom = setOf(BYTE, SHORT, CHAR, INT),
                narrowTo = setOf(BYTE, SHORT, CHAR),
            )

        private val KOTLIN =
            Rules(
                widen = mapOf(INT to setOf(LONG)),
                narrowFrom = setOf(INT),
                narrowTo = setOf(BYTE, SHORT),
            )
    }
}
