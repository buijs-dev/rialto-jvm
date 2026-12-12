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

/**
 * The types of constants: of a Kotlin `const val`, of a Java field that is `static final` or of an interface, and of
 * an argument of an annotation. A value of one is of the Kotlin class of its name, so of `int` and `Int` an [Int].
 *
 * @property kotlin its qualified name in Kotlin
 * @property java its name in Java: the keyword of a primitive type, or the qualified name of `String`
 * @property holds the values of `Int` a `byte`, `short` or `char` holds, which a whole constant narrows to; none of
 *   another type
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

    /** Its name as [language][java] writes it: `Int` or `int`. */
    fun written(java: Boolean): String = (if (java) this.java else kotlin).substringAfterLast('.')

    /**
     * [value] assigned to this type, as the compiler of a constant converts it: to its own type; in Java widened to a
     * larger one, `char` to `int` as well, or a whole number of at most `int` narrowed to a `byte`, `short` or `char`
     * that holds it; in Kotlin an `Int` widened to a `Long`, or narrowed to a `Byte` or `Short` that holds it, as an
     * integer literal is. Null when this type does not take it.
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

    /** Which types a language converts a constant to besides its own: the larger ones, and the smaller that hold it. */
    private class Rules(
        val widen: Map<ConstantType, Set<ConstantType>>,
        val narrowFrom: Set<ConstantType>,
        val narrowTo: Set<ConstantType>,
    )

    companion object {
        /** The type of [value]; null for a value of no type of a constant, such as an array. */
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
