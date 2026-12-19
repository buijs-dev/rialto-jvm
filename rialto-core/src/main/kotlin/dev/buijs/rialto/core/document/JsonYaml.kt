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
package dev.buijs.rialto.core.document

import dev.buijs.rialto.core.api.document.LocatedDocument
import org.snakeyaml.engine.v2.api.lowlevel.Parse
import org.snakeyaml.engine.v2.events.AliasEvent
import org.snakeyaml.engine.v2.events.CollectionEndEvent
import org.snakeyaml.engine.v2.events.CollectionStartEvent
import org.snakeyaml.engine.v2.events.Event
import org.snakeyaml.engine.v2.events.MappingStartEvent
import org.snakeyaml.engine.v2.events.NodeEvent
import org.snakeyaml.engine.v2.events.ScalarEvent
import org.snakeyaml.engine.v2.nodes.Tag
import org.snakeyaml.engine.v2.resolver.CoreScalarResolver
import java.util.Optional

/**
 * Checks that a YAML contract or fragment uses only what JSON can express (K1.11).
 *
 * That means every key a string, no anchors or aliases, and no tags other than those of the YAML 1.2 core schema.
 * None of those has a JSON form, so reading on would drop or change what the author wrote; an alias can also make a
 * document that grows exponentially when expanded.
 *
 * It reads the events of snakeyaml-engine, the parser under Jackson, because Jackson's tokens no longer say how a
 * key was written: `1:` and `"1":` both arrive as the name "1". [LocatedDocument] runs it after Jackson has read
 * the document, so a document that is no valid YAML keeps Jackson's message.
 */
internal object JsonYaml {
    /** YAML that JSON cannot express, found at [line] and [column] (both counted from 1). */
    class NotJson(
        val reason: String,
        val line: Int,
        val column: Int,
    ) : IllegalArgumentException("$reason at line $line, column $column")

    private const val CORE = "tag:yaml.org,2002:"

    /** The tags of the YAML 1.2 core schema in full, as the parser reports `!!str` and the others. */
    private val coreTags = listOf("str", "int", "float", "bool", "null", "map", "seq").map { CORE + it }.toSet()

    // Without merge keys: `<<` is a plain string here, and merging needs an alias, which is rejected anyway.
    private val resolver = CoreScalarResolver(false)

    /** A mapping or list that is open; for a mapping, [key] tells whether its next node is a key. */
    private class Open(
        val mapping: Boolean,
    ) {
        var key = mapping
    }

    /** Throws [NotJson] at the first element of [text] that JSON cannot express. */
    fun check(text: String) {
        val open = ArrayDeque<Open>()
        Parse(ContractMapper.yamlSettings).parseString(text).forEach { event ->
            when (event) {
                is AliasEvent -> {
                    throw notJson(event, "The alias '*${event.alias.value}'")
                }
                is ScalarEvent -> {
                    if (node(event, event.tag, open) && !isString(event)) {
                        throw notJson(event, "The key '${event.value}', which is not a string,")
                    }
                }
                is CollectionStartEvent -> {
                    // A mapping or list as a key never gets here: Jackson rejects it while reading.
                    node(event, event.tag, open)
                    open.addLast(Open(event is MappingStartEvent))
                }
                is CollectionEndEvent -> {
                    open.removeLast()
                }
            }
        }
    }

    /**
     * Checks the anchor and [tag] of a node, and returns whether it is a key of the innermost [open] mapping.
     *
     * Keys and values alternate, so the node after a key is not a key.
     */
    private fun node(
        event: NodeEvent,
        tag: Optional<String>,
        open: ArrayDeque<Open>,
    ): Boolean {
        if (event.anchor.isPresent) {
            throw notJson(event, "The anchor '&${event.anchor.get().value}'")
        }

        if (tag.isPresent && tag.get() !in coreTags) {
            throw notJson(event, "The tag '${tag.get()}'")
        }

        val parent = open.lastOrNull() ?: return false
        val key = parent.key
        parent.key = parent.mapping && !key
        return key
    }

    /**
     * Whether a scalar is a string.
     *
     * A tagged scalar is judged by its tag; otherwise a quoted scalar is always a string and a plain one by its text.
     */
    private fun isString(event: ScalarEvent): Boolean =
        when {
            event.tag.isPresent -> event.tag.get() == CORE + "str"
            event.isPlain -> isPlainString(event.value)
            else -> true
        }

    /** Whether [text] without quotes is a string, and not a number, a boolean or null. */
    fun isPlainString(text: String): Boolean = resolver.resolve(text, true) == Tag.STR

    /** Returns the [NotJson] to throw for [what] at the place of [event]. */
    private fun notJson(
        event: Event,
        what: String,
    ): NotJson {
        val mark = event.startMark.get()
        return NotJson("$what has no JSON form", mark.line + 1, mark.column + 1)
    }
}
