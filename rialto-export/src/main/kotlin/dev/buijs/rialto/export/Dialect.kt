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

import dev.buijs.rialto.core.model.api.TypeExpression.Scalar
import dev.buijs.rialto.export.constants.ConstantType
import dev.buijs.rialto.export.jvmsource.SourceLanguage
import dev.buijs.rialto.export.jvmsource.TypeRef
import dev.buijs.rialto.export.names.JavaModules

/**
 * The differences between the languages of the sources, with one dialect per [SourceLanguage] of the same name.
 *
 * A dialect holds the names of the types and the default imports of its language. It also holds the wording for
 * findings and hints, such as the kind of class that holds properties.
 */
internal enum class Dialect {
    KOTLIN {
        override val language = "Kotlin"
        override val scalars =
            SCALARS +
                mapOf(
                    "kotlin.String" to Scalar.STRING,
                    "kotlin.Int" to Scalar.INT32,
                    "kotlin.Short" to Scalar.INT32,
                    "kotlin.Long" to Scalar.INT64,
                    "kotlin.Double" to Scalar.FLOAT64,
                    "kotlin.Float" to Scalar.FLOAT64,
                    "kotlin.Boolean" to Scalar.BOOLEAN,
                    "kotlin.ByteArray" to Scalar.BYTES,
                    "kotlin.Any" to Scalar.JSON,
                )
        override val primitives = emptySet<String>()
        override val lists =
            setOf(
                "kotlin.collections.List",
                "kotlin.collections.MutableList",
                "kotlin.collections.Collection",
                "kotlin.collections.Iterable",
            )
        override val sets = setOf("kotlin.collections.Set", "kotlin.collections.MutableSet")
        override val maps = setOf("kotlin.collections.Map", "kotlin.collections.MutableMap")
        override val text = "kotlin.String"
        override val anything = "kotlin.Any"
        override val defaultImports =
            listOf(
                "kotlin",
                "kotlin.annotation",
                "kotlin.collections",
                "kotlin.comparisons",
                "kotlin.io",
                "kotlin.ranges",
                "kotlin.sequences",
                "kotlin.text",
                "java.lang",
                "kotlin.jvm",
            )
        override val nullable = "a nullable type, such as String?"
        override val properties = "a primary constructor: its parameters are the properties"
        override val enumForms = "an enum class or a sealed interface of data objects"
        override val enumClass = "enum class"
        override val member = "data object"
        override val members = "data objects and data class Other"
        override val holder = "data class"
        override val other = "data class Other(override val wire: String)"
        override val wire = "property, wire: String"

        override fun implementing(
            declaration: String,
            type: String,
        ) = "$declaration : $type"

        override fun isDefault(name: String) = name in BUILT_IN

        override fun listFor(array: TypeRef): String? {
            val element =
                if (array.name == "Array") {
                    array.arguments.joinToString()
                } else {
                    PRIMITIVE_ARRAY.matchEntire(array.name)?.let { it.groupValues[1] }
                }

            return element?.let { "List<$it>" }
        }

        override fun memberExample(enum: String) =
            implementing("data object Standard", enum) + " { override val wire = \"standard\" }"
    },
    JAVA {
        override val language = "Java"
        override val scalars =
            SCALARS +
                mapOf(
                    "java.lang.String" to Scalar.STRING,
                    "int" to Scalar.INT32,
                    "java.lang.Integer" to Scalar.INT32,
                    "short" to Scalar.INT32,
                    "java.lang.Short" to Scalar.INT32,
                    "long" to Scalar.INT64,
                    "java.lang.Long" to Scalar.INT64,
                    "double" to Scalar.FLOAT64,
                    "java.lang.Double" to Scalar.FLOAT64,
                    "float" to Scalar.FLOAT64,
                    "java.lang.Float" to Scalar.FLOAT64,
                    "boolean" to Scalar.BOOLEAN,
                    "java.lang.Boolean" to Scalar.BOOLEAN,
                    "byte[]" to Scalar.BYTES,
                    "java.lang.Object" to Scalar.JSON,
                )
        override val primitives = setOf("int", "short", "long", "double", "float", "boolean", "byte", "char")
        override val lists = setOf("java.util.List", "java.util.Collection", "java.lang.Iterable")
        override val sets = setOf("java.util.Set")
        override val maps = setOf("java.util.Map")
        override val text = "java.lang.String"
        override val anything = "java.lang.Object"
        override val defaultImports = listOf("java.lang")
        override val nullable = "@Nullable, such as @Nullable String"
        override val properties = "to be a record: its components are the properties"
        override val enumForms = "an enum or a sealed interface of records"
        override val enumClass = "enum"
        override val member = "record"
        override val members = "records"
        override val holder = "record with components"
        override val other = "record Other(String wire)"
        override val wire = "component, String wire"

        override fun implementing(
            declaration: String,
            type: String,
        ) = "$declaration implements $type"

        override fun isDefault(name: String): Boolean = JavaModules.inPackage("java.lang", name)

        override fun listFor(array: TypeRef): String? {
            if (!array.name.endsWith(ARRAY)) {
                return null
            }

            val element = array.copy(name = array.name.removeSuffix(ARRAY), nullable = false)
            return if (element.name in primitives) WRAPPER_LIST else "List<$element>"
        }

        override fun memberExample(enum: String) =
            implementing("record Standard()", enum) + " { public String wire() { return \"standard\"; } }"
    },
    ;

    /** The name of the language, as a hint names it. */
    abstract val language: String

    /** The contract scalar of each type that maps to one, by qualified name, or by keyword for a Java primitive. */
    abstract val scalars: Map<String, String>

    /** The keywords of the primitive types, which cannot be null. Only Java has them. */
    abstract val primitives: Set<String>

    /** The qualified names of the list classes. [sets] and [maps] hold those of the set and map classes. */
    abstract val lists: Set<String>
    abstract val sets: Set<String>
    abstract val maps: Set<String>

    /** The qualified name of `String`. */
    abstract val text: String

    /**
     * The qualified name of the class of any value.
     *
     * A map with `String` keys and nullable values of this class is a JSON object (K2.10).
     */
    abstract val anything: String

    /** The packages that every file imports with `*` by default. The order matters, because the first match wins. */
    abstract val defaultImports: List<String>

    /** The names of the types outside the sources that have a contract type, which are scalars and collections. */
    val known: Set<String> by lazy { scalars.keys + collections }

    /** The types of constants by name. A name is a qualified name, or a keyword for a primitive type of Java. */
    val constantTypes: Map<String, ConstantType> by lazy {
        ConstantType.entries.associateBy { if (this == JAVA) it.java else it.kotlin }
    }

    /** The qualified names of all collection classes, which are the lists, sets and maps. */
    val collections: Set<String> by lazy { lists + sets + maps }

    /** How to make a property nullable, in the words of a hint. */
    abstract val nullable: String

    /** What a class needs to have properties, in the words a hint puts after "needs". */
    abstract val properties: String

    /** The forms an enum may take, as a hint names them. */
    abstract val enumForms: String

    /** The keyword or keywords that declare an enum in the language. */
    abstract val enumClass: String

    /** The form of a member of an enum in the sealed form. */
    abstract val member: String

    /** The forms in the body of an enum in the sealed form. */
    abstract val members: String

    /** The form that holds an unknown value of an extensible enum in the sealed form. */
    abstract val holder: String

    /** The declaration of the [holder] of an unknown value. */
    abstract val other: String

    /** The one property of [other], in the words a finding puts after "exactly one". */
    abstract val wire: String

    /** Returns [declaration] written as a subtype of [type]. */
    abstract fun implementing(
        declaration: String,
        type: String,
    ): String

    /** Returns an example member of [enum] in the sealed form, with its wire value. */
    abstract fun memberExample(enum: String): String

    /**
     * Returns whether [name] is the simple name of a default class that an import with `*` cannot replace.
     *
     * In Kotlin these are only the built-in classes, which are found before an import with `*`. In Java they are the
     * classes of `java.lang`, because the same name from an import with `*` makes the name ambiguous.
     */
    abstract fun isDefault(name: String): Boolean

    /**
     * Returns the list type that a hint suggests in place of [array], or null when [array] is not an array.
     *
     * The suggestion is `List<String>` for both `Array<String>` and `String[]`. For a Java array of primitives the
     * suggestion names a list of the wrapper type. Only the name of the type tells whether it is an array.
     */
    abstract fun listFor(array: TypeRef): String?

    companion object {
        private const val ARRAY = "[]"
        private const val WRAPPER_LIST = "List of its wrapper type, such as List<Integer>"

        /**
         * Matches a Kotlin array of primitives, such as `IntArray`. `ByteArray` does not match, because it is a scalar.
         */
        private val PRIMITIVE_ARRAY = Regex("(Boolean|Char|Short|Int|Long|Float|Double)Array")

        fun of(language: SourceLanguage): Dialect = valueOf(language.name)
    }
}

/**
 * The simple names of the built-in classes of Kotlin, which are found before an import with `*`.
 *
 * The classes come from the packages `kotlin`, `kotlin.collections`, `kotlin.ranges` and `kotlin.annotation`. The list
 * was measured with Kotlin 2.4.21.
 *
 * Other names that Kotlin imports by default come after an import with `*`. Examples are the class `kotlin.Pair` and
 * the type alias `ArrayList`.
 */
private val BUILT_IN =
    setOf(
        "Annotation",
        "AnnotationRetention",
        "AnnotationTarget",
        "Any",
        "Array",
        "Boolean",
        "BooleanArray",
        "BooleanIterator",
        "Byte",
        "ByteArray",
        "ByteIterator",
        "Char",
        "CharArray",
        "CharIterator",
        "CharProgression",
        "CharRange",
        "CharSequence",
        "Cloneable",
        "ClosedRange",
        "Collection",
        "Comparable",
        "ContextFunctionTypeParams",
        "Deprecated",
        "DeprecatedSinceKotlin",
        "DeprecationLevel",
        "Double",
        "DoubleArray",
        "DoubleIterator",
        "DslMarker",
        "Enum",
        "ExperimentalStdlibApi",
        "ExperimentalSubclassOptIn",
        "ExtensionFunctionType",
        "Float",
        "FloatArray",
        "FloatIterator",
        "Function",
        "IgnorableReturnValue",
        "Int",
        "IntArray",
        "IntIterator",
        "IntProgression",
        "IntRange",
        "Iterable",
        "Iterator",
        "List",
        "ListIterator",
        "Long",
        "LongArray",
        "LongIterator",
        "LongProgression",
        "LongRange",
        "Map",
        "MustBeDocumented",
        "MustUseReturnValues",
        "MutableCollection",
        "MutableIterable",
        "MutableIterator",
        "MutableList",
        "MutableListIterator",
        "MutableMap",
        "MutableSet",
        "Nothing",
        "Number",
        "OpenEndRange",
        "OptIn",
        "ParameterName",
        "PublishedApi",
        "Repeatable",
        "ReplaceWith",
        "RequiresOptIn",
        "Retention",
        "Set",
        "Short",
        "ShortArray",
        "ShortIterator",
        "SinceKotlin",
        "String",
        "SubclassOptInRequired",
        "Suppress",
        "Target",
        "Throwable",
        "Unit",
        "UnsafeVariance",
    )

/** The class of a decimal number, which `@Decimal` makes `decimal(p,s)`. */
internal const val BIG_DECIMAL = "java.math.BigDecimal"

/** The scalars of both languages, as the JDK and Jackson name them. */
private val SCALARS =
    mapOf(
        BIG_DECIMAL to Scalar.DECIMAL,
        "java.util.UUID" to Scalar.UUID,
        "java.net.URI" to Scalar.STRING,
        "java.net.URL" to Scalar.STRING,
        "java.time.LocalDate" to Scalar.DATE,
        "java.time.LocalTime" to Scalar.LOCAL_TIME,
        "java.time.LocalDateTime" to Scalar.LOCAL_DATE_TIME,
        "java.time.Instant" to Scalar.INSTANT,
        "java.time.OffsetDateTime" to Scalar.OFFSET_DATE_TIME,
        "java.time.ZonedDateTime" to Scalar.ZONED_DATE_TIME,
        "java.time.Duration" to Scalar.DURATION,
        "java.time.Period" to Scalar.PERIOD,
        // Uninterpreted JSON (K2.10), of Jackson 3 and of Jackson 2.
        "tools.jackson.databind.JsonNode" to Scalar.JSON,
        "com.fasterxml.jackson.databind.JsonNode" to Scalar.JSON,
    )
