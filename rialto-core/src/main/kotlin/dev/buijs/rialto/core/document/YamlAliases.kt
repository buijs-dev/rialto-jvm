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

import dev.buijs.rialto.core.api.document.Position
import org.snakeyaml.engine.v2.api.lowlevel.Parse
import org.snakeyaml.engine.v2.events.AliasEvent
import org.snakeyaml.engine.v2.events.NodeEvent
import tools.jackson.databind.JsonNode
import java.nio.file.Path

/**
 * Resolves the aliases of one YAML document, each to the node of its anchor.
 *
 * An alias stands for the last anchor of that name before it, and shares that anchor's node. A few lines can so stand
 * for more elements than fit in memory once they are followed; more than [MAX_REPEATED] repeated elements are refused.
 *
 * Jackson tells an alias apart, but not the anchor of a scalar, so [anchors] come from the events of snakeyaml-engine,
 * the parser under Jackson: the name of each anchor by the place of its node.
 */
internal class YamlAliases(
    private val anchors: Map<Position, String>,
) {
    /** The node of an anchor (null while it is still being read) and how many elements it holds, itself included. */
    private class Anchored {
        var node: JsonNode? = null
        var elements = 0L
    }

    private val named = mutableMapOf<String, Anchored>()

    /** How many elements were read so far, and how many of those through an alias. */
    private var elements = 0L
    private var repeated = 0L

    /**
     * Reads the node at [place] with [read], and counts it.
     *
     * When the node has an anchor it is kept for the aliases after it. It is registered before it is read, so that an
     * alias inside the node itself is found and refused by [follow].
     */
    fun <T : JsonNode> node(
        place: Position,
        read: () -> T,
    ): T {
        val before = elements++
        val name = anchors[place] ?: return read()
        val anchored = Anchored().also { named[name] = it }
        return read().also {
            anchored.node = it
            anchored.elements = elements - before
        }
    }

    /**
     * Returns the node the alias [name] at [place] stands for.
     *
     * @throws IllegalArgumentException when there is none, when the alias is in that node itself, or when the aliases
     *   repeat too much
     */
    fun follow(
        name: String,
        place: Position,
    ): JsonNode {
        val at = "line ${place.line}, column ${place.column}"
        val anchored = requireNotNull(named[name]) { "The alias '*$name' at $at has no anchor before it" }
        val node =
            requireNotNull(anchored.node) {
                "The alias '*$name' at $at is in the node it stands for, which so has no end"
            }

        // The node itself was counted where the alias was read.
        elements += anchored.elements - 1
        repeated += anchored.elements
        require(repeated <= MAX_REPEATED) { "The aliases up to $at repeat more than $MAX_REPEATED elements" }
        return node
    }

    companion object {
        /** The most elements the aliases of a document may stand for together. */
        const val MAX_REPEATED = 1_000_000

        /** Collects the anchors of [text], the YAML of [file]. */
        fun of(
            file: Path,
            text: String,
        ): YamlAliases {
            // Most documents have no anchor, and need no second look.
            if ('&' !in text) {
                return YamlAliases(emptyMap())
            }

            val anchors = mutableMapOf<Position, String>()
            Parse(ContractMapper.yamlSettings)
                .parseString(text)
                .filterIsInstance<NodeEvent>()
                // An alias is the one node event whose anchor is that of another node.
                .filter { it.anchor.isPresent && it !is AliasEvent }
                .forEach { event ->
                    val mark = event.startMark.get()
                    anchors[Position(file, mark.line + 1, mark.column + 1)] = event.anchor.get().value
                }

            return YamlAliases(anchors)
        }
    }
}
