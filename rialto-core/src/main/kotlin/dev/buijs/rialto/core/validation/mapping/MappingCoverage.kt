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
import dev.buijs.rialto.core.model.TypeDecl
import dev.buijs.rialto.core.model.Values
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.Pointer

/**
 * The coverage of one mapping entry (M2.8, `RIALTO-P025`): in each direction, each required property of the output
 * is covered, and toward the source no two entries fill the same path, or one a path inside the other's (C5.2).
 *
 * The names the entry uses are judged by [MappingNames].
 */
internal class MappingCoverage(
    private val context: CheckContext,
    private val mapping: Mapping,
    private val source: MappingSide,
    private val target: MappingSide,
    private val at: Pointer,
) {
    /** The discriminator of each union one of the sides is a variant of. */
    private val discriminators: Set<String> =
        context.contract.types.values
            .filterIsInstance<TypeDecl.Union>()
            .filter { union -> union.variants.values.any { it == source.reference || it == target.reference } }
            .map { it.discriminator }
            .toSet()

    /**
     * One direction of the mapping, from [input] to [output], named [label] in a finding; [produces] tells whether
     * an entry produces a property of the output.
     */
    private class Direction(
        val input: MappingSide,
        val output: MappingSide,
        val label: String,
        val produces: (String) -> Boolean,
    )

    fun run() {
        if (mapping.direction != Values.TO_SOURCE) {
            coverage(
                Direction(input = source, output = target, label = Values.TO_TARGET, produces = ::producedInTarget),
            )
        }

        if (mapping.direction != Values.TO_TARGET) {
            coverage(
                Direction(input = target, output = source, label = Values.TO_SOURCE, produces = ::producedInSource),
            )
            competing()
        }
    }

    private fun error(
        message: String,
        pointer: Pointer,
        hint: String,
        requirement: String = "M2.8",
    ) = context.error(Code.MAPPING_COVERAGE, message, pointer.text, hint, requirement)

    /**
     * Each required property of the output of one direction is covered: by the entry that produces it (with
     * `source`, `converter`, `custom: true` or `version: stored`), or by a property of the input with the same name
     * that is not ignored. In a mapping of a union variant, the variant's constant covers the discriminator.
     */
    private fun coverage(direction: Direction) {
        val output = direction.output
        val input = direction.input
        val required = output.required ?: return
        val ignored = mapping.ignore.toSet()
        required
            .filterNot { name ->
                val passedOn = name in input.names && name !in ignored
                val covered = direction.produces(name) || passedOn
                covered || name in discriminators
            }.forEach { name ->
                error(
                    message =
                        "Required property '$name' of ${output.reference} has no coverage ${direction.label} from " +
                            input.reference,
                    pointer = at,
                    hint =
                        "Map it under properties (source, converter, custom: true), or give ${input.reference} a " +
                            "property '$name' that is not ignored",
                )
            }
    }

    /**
     * C5.2: toward the source, each entry fills its `source` path, or the property of its key without one. Two
     * entries that fill the same path, or one a path inside the other's, compete: the mapping is ambiguous.
     */
    private fun competing() {
        val filled = mutableMapOf<String, String>()
        mapping.properties
            .filterValues { it.presence == null }
            .forEach { (key, entry) ->
                (entry.source?.paths ?: listOf(key)).distinct().forEach { path ->
                    val other = filled.entries.firstOrNull { (seen, _) -> overlaps(seen, path) }
                    if (other == null) {
                        filled[path] = key
                    } else {
                        error(
                            message =
                                "'$key' and '${other.value}' both fill '$path' of ${source.reference} " +
                                    "${Values.TO_SOURCE}",
                            pointer = at / Keys.PROPERTIES / key,
                            hint = "Map the property from one entry, or make the others toTarget only",
                            requirement = "C5.2",
                        )
                    }
                }
            }
    }

    /** Whether two paths are the same, or one is inside the other. */
    private fun overlaps(
        one: String,
        other: String,
    ): Boolean {
        val (short, long) = listOf(one, other).sortedBy { it.length }
        return long == short || long.startsWith("$short.")
    }

    /** Whether an entry produces [name] toward the target: its key or a path under it, a presence flag included. */
    private fun producedInTarget(name: String): Boolean =
        mapping.properties.keys.any { it == name || it.startsWith("$name.") }

    /** Whether an entry produces [name] toward the source: its `source`, or its key when it has no `source`. */
    private fun producedInSource(name: String): Boolean =
        mapping.properties.any { (key, entry) ->
            val paths = entry.source?.paths ?: listOf(key)
            entry.presence == null && paths.any { it.substringBefore('.') == name }
        }
}
