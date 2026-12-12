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

import dev.buijs.rialto.export.jvmsource.SourceLanguage
import dev.buijs.rialto.export.jvmsource.TypeRef

/**
 * What differs between the languages of the sources, one dialect per [SourceLanguage] of the same name: the names
 * of their types, and the forms a finding or hint names, such as the class that holds properties.
 */
internal enum class Dialect {
    KOTLIN {
        override val language = "Kotlin"
        override val scalars =
            SCALARS +
                mapOf(
                    "kotlin.String" to "string",
                    "kotlin.Int" to "int32",
                    "kotlin.Short" to "int32",
                    "kotlin.Long" to "int64",
                    "kotlin.Double" to "float64",
                    "kotlin.Float" to "float64",
                    "kotlin.Boolean" to "boolean",
                    "kotlin.ByteArray" to "bytes",
                    "kotlin.Any" to "json",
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

        override fun defaultFirst(name: String) =
            "the built-in class $name of Kotlin, which goes before an import with *"

        override fun memberExample(enum: String) =
            implementing("data object Standard", enum) + " { override val wire = \"standard\" }"
    },
    JAVA {
        override val language = "Java"
        override val scalars =
            SCALARS +
                mapOf(
                    "java.lang.String" to "string",
                    "int" to "int32",
                    "java.lang.Integer" to "int32",
                    "short" to "int32",
                    "java.lang.Short" to "int32",
                    "long" to "int64",
                    "java.lang.Long" to "int64",
                    "double" to "float64",
                    "java.lang.Double" to "float64",
                    "float" to "float64",
                    "java.lang.Float" to "float64",
                    "boolean" to "boolean",
                    "java.lang.Boolean" to "boolean",
                    "byte[]" to "bytes",
                    "java.lang.Object" to "json",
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

        override fun defaultFirst(name: String) = "ambiguous with java.lang.$name, as both are imported with *"

        override fun memberExample(enum: String) =
            implementing("record Standard()", enum) + " { public String wire() { return \"standard\"; } }"
    },
    ;

    /** The name of the language, as a hint names it. */
    abstract val language: String

    /** The contract scalar of each type that is one, by its qualified name; a Java primitive by its keyword. */
    abstract val scalars: Map<String, String>

    /** The types that cannot be null; a nullable one is no type. */
    abstract val primitives: Set<String>

    /** The collections, by their qualified names. */
    abstract val lists: Set<String>
    abstract val sets: Set<String>
    abstract val maps: Set<String>

    /** The class of text, `String`. */
    abstract val text: String

    /** The class of any value, which as the value of a map with keys of `String` makes it a JSON object (K2.10). */
    abstract val anything: String

    /** The packages every file imports with `*` by default, the first before the next where that matters. */
    abstract val defaultImports: List<String>

    /** The qualified names of the classes outside the sources that have a contract type. */
    val known: Set<String> by lazy { scalars.keys + collections }

    /** The types of constants by their names: their qualified names, and in Java the keywords of primitive types. */
    val constantTypes: Map<String, ConstantType> by lazy {
        ConstantType.entries.associateBy { if (this == JAVA) it.java else it.kotlin }
    }

    /** The classes of its lists, sets and maps. */
    val collections: Set<String> by lazy { lists + sets + maps }

    /** How a property is made nullable. */
    abstract val nullable: String

    /** What a class needs to have properties, after "needs". */
    abstract val properties: String

    /** The forms of an enum. */
    abstract val enumForms: String

    /** What the language calls an enum. */
    abstract val enumClass: String

    /** The form of a member of an enum in the sealed form. */
    abstract val member: String

    /** The forms in the body of an enum in the sealed form. */
    abstract val members: String

    /** The form that holds an unknown value of an extensible enum in the sealed form. */
    abstract val holder: String

    /** The declaration of the [holder] of an unknown value. */
    abstract val other: String

    /** The one property of [other], after "exactly one". */
    abstract val wire: String

    /** [declaration] declared as a subtype of [type]. */
    abstract fun implementing(
        declaration: String,
        type: String,
    ): String

    /** A member of [enum] in the sealed form, with its wire value. */
    abstract fun memberExample(enum: String): String

    /**
     * Whether a class its language imports by default has the simple name [name], so that no class of that name is
     * found through an import with `*`: in Kotlin a built-in class goes before it, and in Java one of `java.lang` makes
     * it ambiguous.
     */
    abstract fun isDefault(name: String): Boolean

    /** What [name] is where an import with `*` should bring it, but a class imported by default comes first. */
    abstract fun defaultFirst(name: String): String

    /**
     * The list to declare in place of [array], as a hint writes it: `List<String>` for an `Array<String>` or a
     * `String[]`; null when [array] is no array, as far as its name tells.
     */
    abstract fun listFor(array: TypeRef): String?

    companion object {
        private const val ARRAY = "[]"
        private const val WRAPPER_LIST = "List of its wrapper type, such as List<Integer>"

        /** An array of a primitive of Kotlin, such as `IntArray`; a `ByteArray` is a scalar. */
        private val PRIMITIVE_ARRAY = Regex("(Boolean|Char|Short|Int|Long|Float|Double)Array")

        fun of(language: SourceLanguage): Dialect = valueOf(language.name)
    }
}

/**
 * The built-in classes of Kotlin, of the packages `kotlin`, `kotlin.collections`, `kotlin.ranges` and
 * `kotlin.annotation`, by their simple names: those a name finds before an import with `*`, as measured with Kotlin
 * 2.4.21. Every other class of a package Kotlin imports by default, `kotlin.Pair` or a type alias such as `ArrayList`,
 * comes after it.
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
        BIG_DECIMAL to "decimal",
        "java.util.UUID" to "uuid",
        "java.net.URI" to "string",
        "java.net.URL" to "string",
        "java.time.LocalDate" to "date",
        "java.time.LocalTime" to "time",
        "java.time.LocalDateTime" to "localDateTime",
        "java.time.Instant" to "instant",
        "java.time.OffsetDateTime" to "offsetDateTime",
        "java.time.ZonedDateTime" to "zonedDateTime",
        "java.time.Duration" to "duration",
        "java.time.Period" to "period",
        // Uninterpreted JSON (K2.10), of Jackson 3 and of Jackson 2.
        "tools.jackson.databind.JsonNode" to "json",
        "com.fasterxml.jackson.databind.JsonNode" to "json",
    )
