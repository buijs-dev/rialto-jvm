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

import dev.buijs.rialto.core.document.ContractMapper
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.name
import kotlin.io.path.writeText

/**
 * The class that declares a type or shape of an exported contract, and for an enum the constant of each member.
 *
 * A generator of JVM code names the authored classes from it, instead of guessing them from the contract or reading
 * the sources again (docs/annotations.md, "The type index").
 *
 * @property className the qualified name, with the classes it is nested in: `q.Outer.Inner`
 * @property enum for an enum, how its members are declared; null for another type and for a shape
 * @property members for an enum, per member as the contract writes it, the name of its constant or nested class
 * @property other for an extensible enum, the nested class that holds an unknown value
 */
internal data class IndexedClass(
    val className: String,
    val enum: EnumForm? = null,
    val members: Map<String, String> = emptyMap(),
    val other: String? = null,
)

/** How the members of an enum are declared, as the type index writes it. */
internal enum class EnumForm(
    val json: String,
) {
    /** The constants of a Kotlin `enum class` or a Java `enum`. */
    CONSTANTS("constants"),

    /** The `data object`s nested in a Kotlin sealed interface. */
    OBJECTS("objects"),

    /** The records without components nested in a Java sealed interface; each value is a new instance. */
    RECORDS("records"),
}

/** The type index of an exported contract: the file, and how it is written. */
internal object TypeIndex {
    /** Returns where the type index of the contract [output] is written: `contract.jvm.json` for `contract.rialto.yaml`. */
    fun of(output: Path): Path =
        output.resolveSibling(output.name.replaceFirst(ContractExporter.CONTRACT_SUFFIX, ".jvm.json"))

    /** Writes the classes of the exported [types] and [shapes] to [path], in the order of the contract. */
    fun write(
        path: Path,
        types: Map<String, IndexedClass>,
        shapes: Map<String, IndexedClass>,
    ) {
        val nodes = JsonNodeFactory.instance
        val root = nodes.objectNode()
        root.set("types", section(types))
        root.set("shapes", section(shapes))
        path.toAbsolutePath().parent.createDirectories()
        path.writeText(ContractMapper.json.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n")
    }

    private fun section(classes: Map<String, IndexedClass>): ObjectNode {
        val section = JsonNodeFactory.instance.objectNode()
        classes.forEach { (name, indexed) -> section.set(name, entry(indexed)) }
        return section
    }

    private fun entry(indexed: IndexedClass): ObjectNode {
        val entry = JsonNodeFactory.instance.objectNode()
        entry.put("class", indexed.className)
        indexed.enum?.let { form ->
            entry.put("enum", form.json)
            val members = entry.putObject("members")
            indexed.members.forEach { (member, constant) -> members.put(member, constant) }
        }

        indexed.other?.let { entry.put("other", it) }
        return entry
    }
}
