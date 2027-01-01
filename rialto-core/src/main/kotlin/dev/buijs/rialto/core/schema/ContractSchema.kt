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

package dev.buijs.rialto.core.schema

import com.networknt.schema.Schema
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SchemaRegistryConfig
import com.networknt.schema.SpecificationVersion
import com.networknt.schema.path.PathType
import dev.buijs.rialto.core.diagnostics.api.Code
import dev.buijs.rialto.core.diagnostics.api.Diagnostic
import dev.buijs.rialto.core.diagnostics.api.Severity
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.utilities.JsonPointer
import dev.buijs.rialto.core.utilities.orBug
import dev.buijs.rialto.core.utilities.pointerOrder
import tools.jackson.databind.JsonNode
import tools.jackson.databind.exc.JsonNodeException
import com.networknt.schema.Error as SchemaError

/**
 * The JSON Schema of the contract format (K1.7), with separate schemas for its parts.
 *
 * The schema is read once from a resource. The tests check that this resource equals the schema of the specification
 * byte for byte.
 *
 * There are three schemas (K5):
 * - [contract] for a whole contract
 * - [include] for the `include` of the root
 * - [fragment] for a fragment of a contract that spans several files
 *
 * Every schema check goes through [check], so all findings have the same form.
 */
internal object ContractSchema {
    /** The only version of the contract format this tooling reads, as a contract states it under the `rialto` key. */
    const val VERSION = "1.0.0"

    private val tree: JsonNode by lazy {
        // Part of this library's jar; the tests check it equals the specification's.
        ContractSchema::class.java
            .getResourceAsStream("contract-1.0.0.schema.json")
            .orBug("The schema of the contract is not in the jar")
            .use { ContractMapper.json.readTree(it) }
    }

    /**
     * The registry for the dialect of the contract schema, JSON Schema 2020-12.
     *
     * It asserts formats, reports locations as JSON Pointers and uses ECMA-262 regular expressions, as JSON Schema
     * defines `pattern` and `format: regex`.
     */
    private val registry: SchemaRegistry =
        SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12) {
            it.schemaRegistryConfig(
                SchemaRegistryConfig
                    .builder()
                    .formatAssertionsEnabled(true)
                    .pathType(PathType.JSON_POINTER)
                    .regularExpressionFactory(Ecma262.factory)
                    .build(),
            )
        }

    /** The schema of a whole contract, in its bundled form. */
    val contract: Schema by lazy { registry.getSchema(tree) }

    /**
     * The schema of the `include` of the root. The bundled form drops that key, so [contract] does not cover it (K5.2).
     */
    val include: Schema by lazy {
        val include =
            tree.path("properties").path(ContractKeys.INCLUDE).asObject().deepCopy().apply {
                put($$"$schema", tree.path($$"$schema").asString())
            }

        registry.getSchema(include)
    }

    /**
     * The schema of only the `sources` of a contract. Other sections are not checked, and `sources` may be missing.
     */
    private val sources: Schema by lazy {
        val properties = ContractMapper.json.createObjectNode()
        properties.set(ContractKeys.SOURCES, tree.path("properties").get(ContractKeys.SOURCES))
        val sources =
            ContractMapper.json.createObjectNode().apply {
                put($$"$schema", tree.path($$"$schema").asString())
                set($$"$defs", tree.get($$"$defs"))
                set("properties", properties)
            }

        registry.getSchema(sources)
    }

    /**
     * The schema of a fragment (K5.2).
     *
     * It has the definitions of the contract schema, with `$defs/fragment` as its root.
     */
    val fragment: Schema by lazy {
        val fragment =
            ContractMapper.json.createObjectNode().apply {
                set($$"$defs", tree.get($$"$defs"))
                set("properties", tree.get("properties"))
                put($$"$ref", $$"#/$defs/fragment")
            }

        registry.getSchema(fragment)
    }

    /**
     * Checks the format version and then the JSON Schema of [document], a contract in its bundled form (K1.1, K1.7).
     *
     * Returns an empty list when both checks pass. A contract of another version only gets `RIALTO-K003`, because this
     * schema does not describe that version.
     *
     * A validation starts with these checks. The bundled form must also pass them before it is written (K5.6).
     */
    fun checkContract(document: LocatedDocument): List<Diagnostic> =
        checkVersion(document).ifEmpty { check(contract, document.root, document) }

    /**
     * Checks the format version of [document] and then its `sources`, and no other section.
     *
     * A run that only reads the sources needs no more than this. The rest of the contract may still have errors.
     */
    fun checkSources(document: LocatedDocument): List<Diagnostic> =
        checkVersion(document).ifEmpty { check(sources, document.root, document) }

    /**
     * Checks the format version of [document], and returns a `RIALTO-K003` when this tool does not read it (K1.1).
     *
     * This check goes before any other, because the schema only describes [VERSION].
     */
    fun checkVersion(document: LocatedDocument): List<Diagnostic> {
        val version = document.root.path(ContractKeys.RIALTO).asString("")
        return if (version == VERSION) {
            emptyList()
        } else {
            listOf(
                Diagnostic(
                    severity = Severity.ERROR,
                    code = Code.UNSUPPORTED_VERSION,
                    message = "Contract format '$version' is not supported",
                    location = document.locate("/${ContractKeys.RIALTO}"),
                    hint = "This tool reads format $VERSION",
                ),
            )
        }
    }

    /**
     * The kinds of type, in the order of the `oneOf` of `$defs/type`.
     *
     * For example: `#/$defs/entityType` gives `entity`.
     */
    private val kinds: List<String> by lazy {
        tree.path($$"$defs").path("type").path("oneOf").values().map {
            it
                .path($$"$ref")
                .asString()
                .removePrefix($$"#/$defs/")
                .removeSuffix("Type")
        }
    }

    /**
     * Returns [findings] without those about kinds other than the one a type declares.
     *
     * The schema of a type is a `oneOf` with one branch per kind. A type with a mistake fails every branch. The
     * validator then also reports why the type is no enum, no union and so on.
     *
     * A type with a known `kind` keeps only the findings of the branch for that kind. The finding that summarizes the
     * `oneOf` is dropped too. A type without a known `kind` keeps all its findings.
     *
     * All types share the same `oneOf`. A summary therefore only affects the findings within its own type.
     */
    private fun ofItsKind(
        findings: List<SchemaError>,
        node: JsonNode,
    ): List<SchemaError> {
        val branches =
            findings
                .filter { it.schemaLocation.toString().endsWith(TYPE_KINDS) }
                .mapNotNull { summary ->
                    val kind = node.at(summary.instanceLocation.toString()).path(ContractKeys.KIND).asString("")
                    val index = kinds.indexOf(kind).takeIf { it >= 0 } ?: return@mapNotNull null
                    summary to "${summary.evaluationPath}/$index/"
                }

        return findings.filterNot { finding ->
            val path = finding.evaluationPath.toString()
            branches.filter { (summary, _) -> within(finding, summary) }.any { (summary, kept) ->
                val otherKind = path.startsWith("${summary.evaluationPath}/") && !path.startsWith(kept)
                finding === summary || otherKind
            }
        }
    }

    /** Returns whether [finding] is about the same type as [summary], or about something inside that type. */
    private fun within(
        finding: SchemaError,
        summary: SchemaError,
    ): Boolean {
        val type = summary.instanceLocation.toString()
        val place = finding.instanceLocation.toString()
        return place == type || place.startsWith("$type/")
    }

    /** The schema location of the `oneOf` of the kinds of type. */
    private const val TYPE_KINDS = $$"#/$defs/type/oneOf"

    /**
     * Validates [node] against [schema] and returns each finding as a `RIALTO-K002` error, sorted by place.
     *
     * An empty list means that [node] is valid. A mistake that the schema reaches in two ways is reported once.
     *
     * The validator stops at a number that does not fit in a long. That number is then the only finding.
     *
     * @param at the pointer of [node] in [document], used to find the file and line of each finding
     */
    fun check(
        schema: Schema,
        node: JsonNode,
        document: LocatedDocument,
        at: String = "",
    ): List<Diagnostic> {
        val findings =
            try {
                messagesOf(ofItsKind(schema.validate(node), node))
                    .distinct()
                    .sortedWith(compareBy(pointerOrder) { it.first })
            } catch (e: JsonNodeException) {
                // The validator reads a number it compares as a long, and throws for one that is no long.
                listOf(pointerOf(e.node, node) to "the number ${e.node.asString()} is out of range")
            }

        // With JSON Pointer locations the root is the empty pointer, so a location appends to [at] as it is.
        return findings.map { (pointer, message) ->
            Diagnostic(
                severity = Severity.ERROR,
                code = Code.SCHEMA,
                message = message,
                location = document.locate(at + pointer),
            )
        }
    }

    /**
     * Returns the place and the message of each of the [findings].
     *
     * An `anyOf` whose branches each require another key gives a finding per branch when all keys are missing. That is
     * one mistake, so these findings become one, which names every key.
     */
    private fun messagesOf(findings: List<SchemaError>): List<Pair<String, String>> {
        val (alternatives, others) = findings.partition { REQUIRED_KEY.containsMatchIn(it.evaluationPath.toString()) }
        val missing =
            alternatives
                .groupBy { it.instanceLocation.toString() to REQUIRED_KEY.replace(it.evaluationPath.toString(), "") }
                .map { (at, group) ->
                    at.first to "one of these properties is required: ${group.joinToString { "'${it.property}'" }}"
                }

        return others.map { it.instanceLocation.toString() to messageOf(it) } + missing
    }

    /** The end of the path to the `required` of a branch of an `anyOf`. */
    private val REQUIRED_KEY = Regex("/anyOf/[0-9]+/required$")

    /**
     * Returns the message of [finding].
     *
     * The validator only says that a `pattern` is no regular expression. When [Ecma262] knows the reason, the message
     * gives that instead.
     */
    private fun messageOf(finding: SchemaError): String {
        val regex = finding.schemaNode.asString("") == REGEX
        val refusal = if (regex) Ecma262.refusal(finding.instanceNode.asString("")) else null
        return refusal ?: finding.message
    }

    /** The `format` of a regular expression in the schema of the contract. */
    private const val REGEX = "regex"

    /**
     * Returns the pointer of [wanted] within [root].
     *
     * [wanted] must be a node of [root] itself, not an equal copy.
     */
    private fun pointerOf(
        wanted: JsonNode,
        root: JsonNode,
    ): String {
        val open = ArrayDeque(listOf("" to root))
        while (open.first().second !== wanted) {
            val (pointer, node) = open.removeFirst()
            node.properties().forEach { (key, value) -> open += pointer + JsonPointer.of(key) to value }
            if (node.isArray) {
                node.values().forEachIndexed { index, value -> open += "$pointer/$index" to value }
            }
        }

        return open.first().first
    }
}
