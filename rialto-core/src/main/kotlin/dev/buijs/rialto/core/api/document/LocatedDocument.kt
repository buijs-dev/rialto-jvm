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

package dev.buijs.rialto.core.api.document

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.diagnostics.Diagnostic
import dev.buijs.rialto.core.api.diagnostics.Location
import dev.buijs.rialto.core.api.diagnostics.Outcome
import dev.buijs.rialto.core.api.diagnostics.Severity
import dev.buijs.rialto.core.api.document.LocatedDocument.Companion.parse
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.document.JsonYaml
import dev.buijs.rialto.core.document.YamlAliases
import dev.buijs.rialto.core.utilities.JsonPointer
import dev.buijs.rialto.io.api.osMessage
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.ObjectReadContext
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode
import tools.jackson.dataformat.yaml.YAMLParser
import java.io.IOException
import java.math.BigDecimal
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readText

/** Where an element of a document was read: the file, which differs per fragment (K5.5), and its line and column. */
public data class Position(
    val file: Path,
    val line: Int,
    val column: Int,
)

/**
 * A YAML or JSON document as a tree, with the file, line and column of every element.
 *
 * Jackson's own trees forget where an element was read, and the JSON Schema and the checks report their findings as
 * JSON Pointers. This class keeps both together, so a finding such as `#/types/Order/properties/id` reaches the
 * author as `orders.rialto.yaml:12:7`. Contracts, fragments and OpenAPI, AsyncAPI and JSON Schema sources are all read
 * through it. For a contract over several files ([ContractFiles][dev.buijs.rialto.core.api.ContractFiles]) [file]
 * is the root and every position keeps the fragment it came from.
 */
public class LocatedDocument internal constructor(
    public val file: Path,
    public val root: ObjectNode,
    internal val positions: Map<String, Position>,
) {
    /**
     * Returns the location of [pointer], or of its nearest ancestor with a known position.
     *
     * This way a missing property is reported at the element that should have it. Without any known position the
     * location is [file] without line and column.
     */
    public fun locate(pointer: String): Location {
        var current = pointer
        while (true) {
            positions[current]?.let { position ->
                return Location(position.file, position.line, position.column, pointer)
            }

            if (current.isEmpty()) {
                return Location(file, pointer = pointer)
            }

            current = current.substringBeforeLast('/', "")
        }
    }

    /**
     * Returns the element at [pointer], or null when there is none.
     *
     * It is also null when [pointer] is no JSON Pointer: not empty and without a leading `/`.
     */
    public fun at(pointer: String): JsonNode? =
        if (pointer.isNotEmpty() && !pointer.startsWith("/")) {
            null
        } else {
            root.at(pointer).takeUnless { it.isMissingNode }
        }

    public companion object {
        private val nodes = JsonNodeFactory.instance

        /** Whether [file] holds JSON, because its name ends in `.json` (any case); any other file holds YAML. */
        public fun isJson(file: Path): Boolean = file.extension.equals("json", ignoreCase = true)

        /** Reads [file] as JSON when its name ends in `.json`, otherwise as YAML; see [parse]. */
        public fun read(file: Path): LocatedDocument = parse(file, file.readText())

        /**
         * Parses [text] as the content of [file], for a document that is not read from a file.
         *
         * [file] itself is not read; it decides the format (JSON when its name ends in `.json`, otherwise YAML) and is
         * the file of every position. The text holds one document, and a mapping holds each key once. A second
         * document, other content after the first, and a key that is used twice all throw: reading on would silently
         * drop what the author wrote. The document is a mapping at the top, as every contract, fragment and source is:
         * a list or a single value throws too. An empty text is an empty mapping.
         *
         * An alias in YAML is read as the node of its anchor, at the place of the alias. A number that JSON does not
         * have, `.inf` or `.nan`, throws. YAML is read up to 64 Mi code points.
         */
        public fun parse(
            file: Path,
            text: String,
        ): LocatedDocument = parse(file, text, contract = false)

        /**
         * Parses like the public [parse]; for a [contract] in YAML it also refuses YAML that JSON cannot express
         * ([JsonYaml], K1.11), aliases included.
         */
        private fun parse(
            file: Path,
            text: String,
            contract: Boolean,
        ): LocatedDocument {
            val factory =
                if (isJson(file)) {
                    ContractMapper.jsonFactory
                } else {
                    ContractMapper.yamlFactory
                }

            factory.createParser(ObjectReadContext.empty(), text).use { parser ->
                parser.nextToken()
                    ?: return LocatedDocument(file, nodes.objectNode(), emptyMap())

                // An alias in a contract is refused below, where JsonYaml names it.
                val aliases = if (contract || isJson(file)) null else YamlAliases.of(file, text)
                val reader = TreeReader(file, parser, aliases)
                val root = reader.readValue("")
                require(root is ObjectNode) {
                    val found =
                        when {
                            root.isArray -> "a list"
                            root.isNull -> "null"
                            else -> "a single value"
                        }

                    "The document is not a mapping but $found"
                }

                val after = parser.nextToken()
                require(after == null) {
                    val location = parser.currentTokenLocation()
                    "Only one document is expected, but more follows at line ${location.lineNr}, " +
                        "column ${location.columnNr}"
                }

                if (contract && !isJson(file)) {
                    JsonYaml.check(text)
                }

                return LocatedDocument(file, root, reader.positions)
            }
        }

        /**
         * Reads a contract or fragment [file] like [read], and reports a failure instead of throwing.
         *
         * A file that cannot be read or parsed, anything other than a mapping, such as a list or a single value, and
         * YAML that JSON cannot express (K1.11) give [Outcome.Nok] with one `RIALTO-K001`.
         */
        internal fun readMapping(file: Path): Outcome<LocatedDocument> =
            try {
                Outcome.Ok(parse(file, file.readText(), contract = true))
            } catch (e: JsonYaml.NotJson) {
                val location = Location(file, e.line, e.column)
                Outcome.Nok(listOf(Diagnostic(Severity.ERROR, Code.UNREADABLE, e.reason, location, null, "K1.11")))
            } catch (e: IOException) {
                // The system's reason: the message of the exception is often only the path, which the finding names.
                unreadable(file, osMessage(e))
            } catch (e: Exception) {
                unreadable(file, e.message ?: "cannot be read")
            }

        private fun unreadable(
            file: Path,
            message: String,
        ): Outcome.Nok = Outcome.Nok(listOf(Diagnostic(Severity.ERROR, Code.UNREADABLE, message, Location(file))))
    }
}

/**
 * Reads the tree of one document from [parser], and remembers per JSON Pointer where its element was read in [file].
 *
 * It follows an alias through [aliases]; without them, an alias is read as a string holding its name.
 */
private class TreeReader(
    private val file: Path,
    private val parser: JsonParser,
    aliases: YamlAliases?,
) {
    private val follows = aliases != null
    private val aliases = aliases ?: YamlAliases(emptyMap())

    private val nodes = JsonNodeFactory.instance

    /** Where each element was read, by its JSON Pointer. */
    val positions = mutableMapOf<String, Position>()

    /** The position of the token the parser is at. */
    private fun position(): Position {
        val location = parser.currentTokenLocation()
        return Position(file, location.lineNr, location.columnNr)
    }

    /** Reads the value the parser is at; [pointer] is its place in the document. */
    fun readValue(pointer: String): JsonNode {
        // The position of a property is that of its name, which readObject has set already.
        val place = position()
        positions.putIfAbsent(pointer, place)
        return aliases.node(place) {
            when (parser.currentToken()) {
                JsonToken.START_OBJECT -> readObject(pointer)
                JsonToken.START_ARRAY -> readArray(pointer)
                JsonToken.VALUE_STRING -> readString(place)
                JsonToken.VALUE_NUMBER_INT -> nodes.numberNode(parser.bigIntegerValue)
                JsonToken.VALUE_NUMBER_FLOAT -> nodes.numberNode(readDecimal(place))
                JsonToken.VALUE_TRUE -> nodes.booleanNode(true)
                JsonToken.VALUE_FALSE -> nodes.booleanNode(false)
                else -> nodes.nullNode()
            }
        }
    }

    /**
     * Reads the string the parser is at, or the node of an alias.
     *
     * Jackson gives an alias as a string too, holding its name.
     */
    private fun readString(place: Position): JsonNode {
        // Only YAML has aliases to follow.
        val alias = follows && (parser as YAMLParser).isCurrentAlias
        return if (alias) aliases.follow(parser.string, place) else nodes.stringNode(parser.string)
    }

    private fun readDecimal(place: Position): BigDecimal {
        if (parser.isNaN) {
            throw JsonYaml.NotJson("The number '${parser.string}' has no JSON form", place.line, place.column)
        }

        return parser.decimalValue
    }

    private fun readObject(pointer: String): ObjectNode {
        val node = nodes.objectNode()
        while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
            val name = parser.currentName()
            val child = "$pointer/${JsonPointer.segment(name)}"
            val position = position()
            require(!node.has(name)) {
                "Duplicate key '$name' at line ${position.line}, column ${position.column}"
            }

            positions[child] = position
            aliases.node(position) { nodes.stringNode(name) }
            parser.nextToken()
            node.set(name, readValue(child))
        }

        return node
    }

    private fun readArray(pointer: String): ArrayNode {
        val node = nodes.arrayNode()
        var index = 0
        while (parser.nextToken() != JsonToken.END_ARRAY) {
            node.add(readValue("$pointer/${index++}"))
        }

        return node
    }
}
