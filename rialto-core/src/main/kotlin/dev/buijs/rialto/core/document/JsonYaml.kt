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
 * **Rules.** Every key must be a string. Anchors and aliases are not allowed, and neither are tags outside the YAML 1.2
 * core schema.
 *
 * **Reason.** None of these has a JSON form, so reading on would drop or change what the author wrote. An alias can
 * also make a document grow exponentially when it is expanded.
 *
 * **Parser.** This class reads the events of snakeyaml-engine, the parser under Jackson, because the tokens of Jackson
 * do not show how a key was written. For example: `1:` and `"1":` both arrive as the name `1`.
 *
 * **Order.** [LocatedDocument] runs this check after Jackson has read the document. Invalid YAML therefore keeps the
 * message of Jackson.
 */
internal object JsonYaml {
    /** YAML that JSON cannot express, found at [line] and [column] (both counted from 1). */
    class NotJson(
        val reason: String,
        val line: Int,
        val column: Int,
    ) : IllegalArgumentException("$reason at line $line, column $column")

    private const val CORE = "tag:yaml.org,2002:"

    /** The tags of the YAML 1.2 core schema in full. The parser reports `!!str` as `tag:yaml.org,2002:str`. */
    private val coreTags = listOf("str", "int", "float", "bool", "null", "map", "seq").map { CORE + it }.toSet()

    // Without merge keys: `<<` is a plain string here, and merging needs an alias, which is rejected anyway.
    private val resolver = CoreScalarResolver(false)

    /**
     * A mapping or list that has started but has not ended yet.
     *
     * For a mapping, [key] tells whether its next node is a key.
     */
    private class Open(
        val mapping: Boolean,
    ) {
        var key = mapping
    }

    /**
     * Checks that JSON can express everything in [text].
     *
     * @throws NotJson at the first element that JSON cannot express
     */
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
     * Checks the anchor and [tag] of a node, and returns whether the node is a key.
     *
     * The node can only be a key when the innermost [open] element is a mapping. Keys and values alternate there, so
     * the node after a key is not a key.
     *
     * @throws NotJson when the node has an anchor, or a tag outside the core schema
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
     * Checks whether a scalar is a string.
     *
     * The tag decides when the scalar has one. Without a tag, a quoted scalar is always a string, and a plain scalar
     * depends on its text.
     */
    private fun isString(event: ScalarEvent): Boolean =
        when {
            event.tag.isPresent -> event.tag.get() == CORE + "str"
            event.isPlain -> isPlainString(event.value)
            else -> true
        }

    /** Checks whether [text] without quotes is a string, and not a number, a boolean or null. */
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
