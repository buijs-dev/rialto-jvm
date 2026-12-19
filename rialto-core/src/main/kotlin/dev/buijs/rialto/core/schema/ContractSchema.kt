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
import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.diagnostics.Diagnostic
import dev.buijs.rialto.core.api.diagnostics.Severity
import dev.buijs.rialto.core.api.document.LocatedDocument
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.model.ContractKeys
import tools.jackson.databind.JsonNode
import com.networknt.schema.Error as SchemaError

/**
 * The JSON Schema of the contract format (K1.7) and the three schemas cut from it.
 *
 * The schema is read once from a resource that must equal the specification's byte for byte. The three schemas are
 * those of the whole contract, of the root's `include`, and of a fragment of a contract over several files (K5).
 * Every schema check goes through [check], so each returns its findings the same way: as `RIALTO-K002`, sorted by
 * place, at the file and line the element was read from.
 */
internal object ContractSchema {
    /** The only version of the contract format (the `rialto` key) this tooling reads, and that of this schema. */
    const val VERSION = "1.0.0"

    private val tree: JsonNode by lazy {
        // Part of this library's jar; the tests check it equals the specification's.
        ContractSchema::class.java.getResourceAsStream("contract-1.0.0.schema.json")!!.use {
            ContractMapper.json.readTree(it)
        }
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

    /** The schema of the root's `include` (K5.2), which the bundled form drops. */
    val include: Schema by lazy {
        val include =
            tree.path("properties").path(ContractKeys.INCLUDE).asObject().deepCopy().apply {
                put($$"$schema", tree.path($$"$schema").asString())
            }

        registry.getSchema(include)
    }

    /** The schema of a fragment (K5.2): the definitions of the contract schema with `$defs/fragment` as its root. */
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
     * Checks the format version (K1.1) and then the JSON Schema (K1.7) of [document], a contract in its bundled form.
     *
     * These are the first checks of a validation, and what the bundled form must pass before it is written (K5.6).
     * Returns an empty list when both pass. A contract of another version is not judged by this schema, so it gets
     * only `RIALTO-K003`.
     */
    fun checkContract(document: LocatedDocument): List<Diagnostic> {
        val version = document.root.path(ContractKeys.RIALTO).asString("")
        if (version != VERSION) {
            return listOf(
                Diagnostic(
                    severity = Severity.ERROR,
                    code = Code.UNSUPPORTED_VERSION,
                    message = "Contract format '$version' is not supported",
                    location = document.locate("/${ContractKeys.RIALTO}"),
                    hint = "This tool reads format $VERSION",
                ),
            )
        }

        return check(contract, document.root, document)
    }

    /** The kinds of type in the order of the `oneOf` of `$defs/type`: `entity` for `#/$defs/entityType`, and so on. */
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
     * Returns [findings] without the noise of the `oneOf` of the kinds of type.
     *
     * A type that fails that `oneOf` fails it in every branch, so the validator also says why it is no entity, no
     * enum, no union and so on. When the type names one of the kinds, only the findings of that branch are its
     * mistakes: the others, and the summary of the `oneOf`, are left out. A type without a known `kind` keeps them all.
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
            branches.any { (summary, kept) ->
                val otherKind = path.startsWith("${summary.evaluationPath}/") && !path.startsWith(kept)
                finding === summary || otherKind
            }
        }
    }

    /** The schema location of the `oneOf` of the kinds of type. */
    private const val TYPE_KINDS = $$"#/$defs/type/oneOf"

    /**
     * Validates [node] against [schema] and returns each finding as a `RIALTO-K002` error, sorted by place.
     *
     * [at] is the pointer of [node] in [document], so each finding is located in [document]. An empty list means
     * [node] is valid.
     */
    fun check(
        schema: Schema,
        node: JsonNode,
        document: LocatedDocument,
        at: String = "",
    ): List<Diagnostic> {
        val findings = ofItsKind(schema.validate(node), node).sortedBy { it.instanceLocation.toString() }

        // With JSON Pointer locations the root is the empty pointer, so a location appends to [at] as it is.
        return findings.map { message ->
            Diagnostic(
                severity = Severity.ERROR,
                code = Code.SCHEMA,
                message = message.message,
                location = document.locate(at + message.instanceLocation),
            )
        }
    }
}
