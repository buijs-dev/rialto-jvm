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
package dev.buijs.rialto.core.index.api

import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.utilities.contractName
import dev.buijs.rialto.io.api.writeAtomically
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * The type index of an exported contract, which names the class of each type and shape.
 *
 * `rialto-export` writes the index next to the contract. A generator of JVM code reads the names of the authored
 * classes from it. Otherwise it would have to guess them from the contract or read the sources again.
 *
 * See "The type index" in docs/annotations.md.
 *
 * @property types the class of each type, by the name of the type, in the order of the contract
 * @property shapes the class of each shape, by the name of the shape, in the order of the contract
 */
public data class TypeIndex(
    val types: Map<String, IndexedClass>,
    val shapes: Map<String, IndexedClass>,
) {
    /**
     * The class of one type or shape.
     *
     * @property className the qualified name, including the classes it is nested in, such as `q.Outer.Inner`
     * @property enum how the members of an enum are declared, or null for another type and for a shape
     * @property members for an enum, the name of the constant or nested class of each member. The key is the member as
     *   the contract writes it.
     * @property other for an extensible enum, the nested class that holds an unknown value
     */
    public data class IndexedClass(
        val className: String,
        val enum: EnumForm? = null,
        val members: Map<String, String> = emptyMap(),
        val other: String? = null,
    )

    /**
     * How the members of an enum are declared.
     *
     * @property json the form as the type index writes it
     */
    public enum class EnumForm(
        public val json: String,
    ) {
        /** The constants of a Kotlin `enum class` or a Java `enum`, such as `Size.small`. */
        CONSTANTS("constants"),

        /** The `data object`s nested in a Kotlin sealed interface, such as `Priority.Standard`. */
        OBJECTS("objects"),

        /**
         * The records without components nested in a Java sealed interface.
         *
         * Each value is a new instance, such as `new Priority.Standard()`.
         */
        RECORDS("records"),
    }

    /**
     * Writes this index to [path] as JSON, in the order of the contract.
     *
     * The file is replaced atomically, just like the contract itself, so a generator never reads a half-written index.
     *
     * @throws IOException when [path] or its directory cannot be written
     */
    public fun write(path: Path) {
        val root = JsonNodeFactory.instance.objectNode()
        root.set(TYPES, section(types))
        root.set(SHAPES, section(shapes))
        path.toAbsolutePath().parent.createDirectories()
        val text = ContractMapper.prettyJson.writeValueAsString(root) + "\n"
        path.writeAtomically(text.toByteArray())
    }

    private fun section(classes: Map<String, IndexedClass>): ObjectNode {
        val section = JsonNodeFactory.instance.objectNode()
        classes.forEach { (name, indexed) -> section.set(name, entry(indexed)) }
        return section
    }

    private fun entry(indexed: IndexedClass): ObjectNode {
        val entry = JsonNodeFactory.instance.objectNode()
        entry.put(CLASS, indexed.className)
        indexed.enum?.let { form ->
            entry.put(ENUM, form.json)
            val members = entry.putObject(MEMBERS)
            indexed.members.forEach { (member, constant) -> members.put(member, constant) }
        }

        indexed.other?.let { entry.put(OTHER, it) }
        return entry
    }

    public companion object {
        private const val TYPES = "types"
        private const val SHAPES = "shapes"
        private const val CLASS = "class"
        private const val ENUM = "enum"
        private const val MEMBERS = "members"
        private const val OTHER = "other"

        /**
         * Returns the path of the type index of [contract], which lies next to it.
         *
         * For example: `contract.jvm.json` for `contract.rialto.yaml`.
         */
        public fun of(contract: Path): Path = contract.resolveSibling(contractName(contract.name) + ".jvm.json")

        /**
         * Reads the type index at [path].
         *
         * @throws IllegalArgumentException when the file cannot be read or is not a type index. The message names the
         *   file.
         */
        public fun read(path: Path): TypeIndex {
            val root =
                try {
                    ContractMapper.json.readTree(path.readText())
                } catch (e: IOException) {
                    throw IllegalArgumentException("Cannot read the type index $path: ${e.message}", e)
                } catch (e: JacksonException) {
                    throw IllegalArgumentException("The type index $path is no JSON: ${e.originalMessage}", e)
                }

            return TypeIndex(
                types = section(root, TYPES, path),
                shapes = section(root, SHAPES, path),
            )
        }

        private fun section(
            root: JsonNode,
            name: String,
            path: Path,
        ): Map<String, IndexedClass> {
            val section = root.path(name)
            require(section.isObject) { "The type index $path has no object '$name'" }
            return section.properties().associate { (key, entry) -> key to indexed(entry, "$path: $name.$key") }
        }

        private fun indexed(
            entry: JsonNode,
            where: String,
        ): IndexedClass {
            val className = entry.path(CLASS)
            require(className.isString) { "$where has no class" }
            val enum =
                entry.path(ENUM).takeUnless(JsonNode::isMissingNode)?.let { form ->
                    val json = form.takeIf(JsonNode::isString)?.asString()
                    EnumForm.entries.firstOrNull { it.json == json }
                        ?: throw IllegalArgumentException("$where: '$form' is no enum form")
                }

            return IndexedClass(
                className = className.asString(),
                enum = enum,
                members = members(entry.path(MEMBERS), where),
                other = entry.path(OTHER).takeUnless(JsonNode::isMissingNode)?.let { nameIn(it, "$where.$OTHER") },
            )
        }

        private fun members(
            node: JsonNode,
            where: String,
        ): Map<String, String> {
            require(node.isMissingNode || node.isObject) { "$where.$MEMBERS is no object" }
            return node.properties().associate { (member, name) ->
                member to nameIn(name, "$where.$MEMBERS.$member")
            }
        }

        private fun nameIn(
            node: JsonNode,
            where: String,
        ): String {
            require(node.isString) { "$where is no name" }
            return node.asString()
        }
    }
}
