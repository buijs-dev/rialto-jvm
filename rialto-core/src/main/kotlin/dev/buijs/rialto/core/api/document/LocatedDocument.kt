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
import dev.buijs.rialto.core.document.Unreadable
import dev.buijs.rialto.core.document.YamlAliases
import dev.buijs.rialto.core.utilities.JsonPointer
import tools.jackson.core.JacksonException
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.ObjectReadContext
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode
import tools.jackson.dataformat.yaml.YAMLParser
import java.math.BigDecimal
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.readText

/**
 * The place where an element of a document was read.
 *
 * @property file the file that holds the element, which can be a fragment of the contract (K5.5)
 */
internal data class Position(
    val file: Path,
    val line: Int,
    val column: Int,
)

/**
 * A YAML or JSON document as a tree, with the file, line and column of every element.
 *
 * **Purpose.** The JSON Schema and the checks report their findings as JSON Pointers. The trees of Jackson do not
 * remember where an element was read, so this class keeps the position next to each pointer. For example: a finding at
 * `#/types/Order/properties/id` is shown to the author as `orders.rialto.yaml:12:7`.
 *
 * **Documents.** This class reads contracts and fragments, and also OpenAPI, AsyncAPI and JSON Schema sources.
 *
 * **Several files.** A contract can consist of several files
 * ([ContractFiles][dev.buijs.rialto.core.api.ContractFiles]). In that case [file] is the root file, and every position
 * names the fragment it came from.
 */
public class LocatedDocument internal constructor(
    public val file: Path,
    public val root: ObjectNode,
    internal val positions: Map<String, Position>,
) {
    /**
     * Returns the location of [pointer], or of its nearest ancestor with a known position.
     *
     * A missing property is therefore reported at the element that should have it. When no position is known, the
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
     * The result is also null when [pointer] is not empty and does not start with `/`, because it is then not a JSON
     * Pointer.
     */
    public fun at(pointer: String): JsonNode? =
        if (pointer.isNotEmpty() && !pointer.startsWith("/")) {
            null
        } else {
            root.at(pointer).takeUnless { it.isMissingNode }
        }

    public companion object {
        private const val BYTE_ORDER_MARK = "\uFEFF"

        private val nodes = JsonNodeFactory.instance

        /**
         * Checks whether [file] holds JSON, which is when its name ends in `.json`, in upper or lower case.
         *
         * Any other file holds YAML.
         */
        public fun isJson(file: Path): Boolean = file.extension.equals("json", ignoreCase = true)

        /**
         * Reads [file] as JSON when its name ends in `.json`, and as YAML otherwise.
         *
         * [parse] describes how the content is read, and which exceptions invalid content gives.
         *
         * @throws java.io.IOException when the file cannot be read
         */
        public fun read(file: Path): LocatedDocument = parse(file, file.readText())

        /**
         * Parses [text] as the content of [file], without reading the file itself.
         *
         * **Format.** The text is JSON when the name of [file] ends in `.json`, and YAML otherwise. [file] is also the
         * file of every position.
         *
         * **Content.** The text holds one document, with a mapping at the top. An empty text is an empty mapping, and a
         * byte order mark at the start is ignored.
         *
         * **Refused content.** Duplicate keys and a second document are refused, because reading on would silently drop
         * what the author wrote.
         *
         * **YAML.** An alias is read as the node of its anchor, at the place of the alias. The text can have at most 64
         * Mi code points.
         *
         * @throws IllegalArgumentException when the document is not a mapping, when a key is used twice, or when more
         *   content follows the document. Also when an alias cannot be followed, or a number has no JSON form (`.inf`
         *   or `.nan`).
         * @throws JacksonException when [text] is not valid JSON or YAML, or is too long
         * @throws org.snakeyaml.engine.v2.exceptions.YamlEngineException instead of [JacksonException], when the
         *   mistake in the YAML is found while its anchors are collected
         */
        public fun parse(
            file: Path,
            text: String,
        ): LocatedDocument = parse(file, text, json = isJson(file), contract = false)

        /**
         * Reads [file], the local copy of a remote source, as JSON or as YAML.
         *
         * The text is read as JSON when the name of [file] ends in `.json`, or when the text starts with `{`. The
         * second rule exists because a URL often does not say that it serves JSON. YAML cannot read all JSON, such as
         * JSON with tabs.
         *
         * Text that starts with `{` but is not valid JSON, such as `{a: 1}`, is read as YAML.
         */
        internal fun readRemote(file: Path): LocatedDocument {
            val text = file.readText()
            if (isJson(file) || !text.removePrefix(BYTE_ORDER_MARK).trimStart().startsWith("{")) {
                return parse(file, text)
            }

            return try {
                parse(file, text, json = true, contract = false)
            } catch (_: JacksonException) {
                parse(file, text)
            }
        }

        /**
         * Parses [content] as JSON when [json] is true, and as YAML otherwise.
         *
         * A [contract] in YAML can only use what JSON can express, so aliases are refused as well (K1.11). [JsonYaml]
         * checks this.
         */
        private fun parse(
            file: Path,
            content: String,
            json: Boolean,
            contract: Boolean,
        ): LocatedDocument {
            val text = content.removePrefix(BYTE_ORDER_MARK)
            val factory =
                if (json) {
                    ContractMapper.jsonFactory
                } else {
                    ContractMapper.yamlFactory
                }

            factory.createParser(ObjectReadContext.empty(), text).use { parser ->
                parser.nextToken()
                    ?: return LocatedDocument(file, nodes.objectNode(), emptyMap())

                // An alias in a contract is refused below, where JsonYaml names it.
                val aliases = if (contract || json) null else YamlAliases.of(file, text)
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

                if (contract && !json) {
                    JsonYaml.check(text)
                }

                return LocatedDocument(file, root, reader.positions)
            }
        }

        /**
         * Reads the contract or fragment [file] like [read], but reports a failure instead of throwing.
         *
         * The result is an [Outcome.Nok] with one `RIALTO-K001` in these cases:
         *
         * - The file cannot be read or parsed.
         * - The document is not a mapping, but for example a list or a single value.
         * - The document is YAML that JSON cannot express (K1.11).
         */
        internal fun readMapping(file: Path): Outcome<LocatedDocument> =
            try {
                Outcome.Ok(parse(file, file.readText(), json = isJson(file), contract = true))
            } catch (e: Exception) {
                val found = Unreadable.of(e)
                val finding =
                    Diagnostic(
                        severity = Severity.ERROR,
                        code = Code.UNREADABLE,
                        message = found.reason,
                        location = Location(file, found.line, found.column),
                        requirementOverride = if (e is JsonYaml.NotJson) "K1.11" else null,
                    )
                Outcome.Nok(listOf(finding))
            }
    }
}

/**
 * Reads the tree of one document from [parser], and remembers where each element was read in [file].
 *
 * Aliases in the document are followed through [aliases]. When that is null, an alias is read as a string that holds
 * its name.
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

    /** Returns the position of the current token of the parser. */
    private fun position(): Position {
        val location = parser.currentTokenLocation()
        return Position(file, location.lineNr, location.columnNr)
    }

    /** Reads the value at the current token of the parser. [pointer] is the place of that value in the document. */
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
     * Reads the string at the current token of the parser, or the node of an alias.
     *
     * Jackson also gives an alias as a string, which holds the name of the alias.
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
