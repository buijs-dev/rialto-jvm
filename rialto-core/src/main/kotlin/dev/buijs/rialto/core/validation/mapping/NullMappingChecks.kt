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
package dev.buijs.rialto.core.validation.mapping

import dev.buijs.rialto.core.diagnostics.Code
import dev.buijs.rialto.core.model.Keys
import dev.buijs.rialto.core.model.Mapping
import dev.buijs.rialto.core.model.PropertyMapping
import dev.buijs.rialto.core.model.SourcePath
import dev.buijs.rialto.core.model.Values
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks that one mapping entry fills no property that does not admit null from one that does (M3.12, `RIALTO-P051`).
 *
 * The pairs are those of [ValueMappingChecks]: each key, also a path key, with its `source` path, and each property
 * of the target mapped by its name alone. Each direction the entry declares is checked on its own. An entry whose
 * value authored code or a converter with `nulls: pass` decides, a presence flag, a stored version and a `source` per
 * form are no pair. A side whose nullability is unknown, such as a property a schema does not declare, is not checked.
 */
internal class NullMappingChecks(
    private val context: CheckContext,
    private val mapping: Mapping,
    private val source: MappingSide,
    private val target: MappingSide,
    private val at: Pointer,
) {
    private val types = ContractTypes(context.contract)
    private val constants = context.contract.discriminatorsOf(source) + context.contract.discriminatorsOf(target)

    fun run() {
        // Each key, and each target property mapped by its name alone.
        val keys = mapping.properties.keys + target.names.filter { it !in mapping.properties }
        keys.forEach { name ->
            val entry = mapping.properties[name] ?: PropertyMapping()
            val sourceName = entry.sourcePath ?: name
            if (!paired(name, sourceName, entry)) {
                return@forEach
            }

            val pointer = if (name in mapping.properties) at / Keys.PROPERTIES / name else at
            val notTooSource = mapping.direction != Values.TO_SOURCE
            val notToTargetPassesNull = !passesNull(entry.converter?.toTarget, entry.converter?.nulls)
            if (notTooSource && notToTargetPassesNull) {
                report(
                    input = source,
                    inputPath = sourceName,
                    output = target,
                    outputPath = name,
                    label = Values.TO_TARGET,
                    pointer = pointer,
                )
            }

            val notTooTarget = mapping.direction != Values.TO_TARGET
            val notToSourcePassesNull = !passesNull(entry.converter?.toSource, entry.converter?.nulls)
            if (notTooTarget && notToSourcePassesNull) {
                report(
                    input = target,
                    inputPath = name,
                    output = source,
                    outputPath = sourceName,
                    label = Values.TO_SOURCE,
                    pointer = pointer,
                )
            }
        }
    }

    /** Reports the pair when [input] at [inputPath] can be null and [output] at [outputPath] has no room for it. */
    private fun report(
        input: MappingSide,
        inputPath: String,
        output: MappingSide,
        outputPath: String,
        label: String,
        pointer: Pointer,
    ) {
        if (canBeNull(input, inputPath) && !acceptsNull(output, outputPath)) {
            context.error(
                code = Code.NULL_MAPPING,
                message =
                    "'$outputPath' of ${output.reference} does not admit null, but '$inputPath' of " +
                        "${input.reference} does ($label)",
                pointer = pointer.text,
                hint =
                    "Make both admit null, or neither; or let a converter with nulls: pass, or custom: true, " +
                        "decide what null becomes",
                requirement = "M3.12",
            )
        }
    }

    /**
     * Returns whether the input [side] can be null at [path]: the property, or one on its path, admits null (M2.8).
     * False when unknown, so an undeclared property is not checked.
     */
    private fun canBeNull(
        side: MappingSide,
        path: String,
    ): Boolean =
        when (side) {
            is MappingSide.Internal -> {
                types.resolvePath(side.reference, path)?.nullable == true
            }
            is MappingSide.External -> {
                val names = path.split('.')
                val prefixes = names.indices.map { names.take(it + 1).joinToString(".") }
                val onPath = prefixes.map { side.at(it) ?: return false }
                onPath.any { it.nullable }
            }
        }

    /**
     * Returns whether the output [side] has room for null at [path]: the property admits null, or, in a schema, is not
     * required, so a null can be left out. True when unknown, so an undeclared property is not checked.
     */
    private fun acceptsNull(
        side: MappingSide,
        path: String,
    ): Boolean =
        when (side) {
            is MappingSide.Internal -> {
                types.resolvePath(side.reference, path)?.property?.nullable ?: true
            }
            is MappingSide.External -> {
                val parent = (if ('.' in path) side.at(path.substringBeforeLast('.')) else side.schema) ?: return true
                val name = path.substringAfterLast('.')
                val schema = parent.properties[name] ?: return true
                schema.nullable || name !in parent.required
            }
        }

    /**
     * Returns whether the target path [name] is a pair with the source path [sourceName]: both name a property of
     * their side, neither is ignored, it is no constant of a variant, and no authored code, presence flag, stored
     * version or `source` per form gives its value.
     */
    private fun paired(
        name: String,
        sourceName: String,
        entry: PropertyMapping,
    ): Boolean {
        val named = sourceName.substringBefore('.') in source.names && name.substringBefore('.') in target.names
        val ignored = listOf(name, sourceName).any { it in mapping.ignore }
        val constant = sourceName in constants || name in constants
        val decided = entry.custom || entry.presence != null || entry.storedVersion || entry.source is SourcePath.Forms
        return named && !ignored && !constant && !decided
    }

    /** Returns whether the converter [function] is called with null itself (`nulls: pass`, M3.9). */
    private fun passesNull(
        function: String?,
        nulls: String?,
    ): Boolean = function != null && nulls == Values.PASS
}
