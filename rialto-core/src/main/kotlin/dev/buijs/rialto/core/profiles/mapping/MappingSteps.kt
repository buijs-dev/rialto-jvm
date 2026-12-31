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
package dev.buijs.rialto.core.profiles.mapping

import dev.buijs.rialto.core.sources.api.Schema

/**
 * Splits the [path] into the names of the properties that it goes through (M2.12).
 *
 * A name of a schema can contain a dot itself. At each step, the longest name that the schema declares wins. When it
 * declares none, the step ends at the next dot.
 *
 * For example: `address.city` is one step when this schema declares a property `address.city`, and otherwise it is
 * `city` inside `address`.
 */
internal fun Schema.stepsOf(path: String): List<String> {
    val segments = path.split('.')
    val candidatePrefixes = segments.indices.map { index -> segments.take(index + 1).joinToString(".") }
    val matchedLength = candidatePrefixes.indexOfLast { it in properties }.coerceAtLeast(0) + 1
    val propertyName = candidatePrefixes[matchedLength - 1]
    val remainingSegments = segments.drop(matchedLength)

    if (remainingSegments.isEmpty()) {
        return listOf(propertyName)
    }

    val nestedSchema = properties[propertyName]?.content()
    val nestedSteps = nestedSchema?.stepsOf(remainingSegments.joinToString(".")) ?: remainingSegments
    return listOf(propertyName) + nestedSteps
}

/**
 * Returns the schema that has the properties of this schema, through the elements of an array and the values of a map.
 *
 * A schema whose elements lead back to itself has no properties, and is returned as it is reached again.
 */
internal fun Schema.content(): Schema {
    val seen = mutableListOf<Schema>()
    var current = this
    while (current.properties.isEmpty() && seen.none(current::isSame)) {
        seen += current
        current = current.items ?: current.additionalProperties ?: return current
    }

    return current
}

/** Returns whether this path is the same as [parent], or leads into a property under it. */
internal fun List<String>.isAtOrUnder(parent: List<String>): Boolean = take(parent.size) == parent

/** Returns the schema at the [path] on this side, or null when one of its names is missing. */
internal fun MappingSide.External.at(path: String): Schema? = at(stepsOf(path))
