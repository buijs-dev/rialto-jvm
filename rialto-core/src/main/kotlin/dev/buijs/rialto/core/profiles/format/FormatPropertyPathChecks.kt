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

package dev.buijs.rialto.core.profiles.format

import dev.buijs.rialto.core.api.diagnostics.Code
import dev.buijs.rialto.core.api.model.TypeDecl
import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.validation.CheckContext
import dev.buijs.rialto.core.validation.ContractTypes
import dev.buijs.rialto.core.validation.Pointer

/**
 * Checks that the properties a projection or shape takes exist on its source (K1.2, `RIALTO-K004`).
 *
 * Unlike a name, a property path can only be resolved through the source's own properties, so these checks use
 * [ContractTypes]. A source that does not exist was reported as a reference, and its properties are not checked. A
 * source without properties (an enum, or a union of value objects) has none to take, so each one asked of it is
 * reported.
 */
internal class FormatPropertyPathChecks(
    private val context: CheckContext,
) {
    private val contract = context.contract
    private val lookup = ContractTypes(contract)

    /**
     * Checks that each path of each projection resolves on its source.
     *
     * A finding for the list form is located by index, for the map form by name. A projection whose sources lead back
     * to itself is reported once, and its paths are not checked (K1.2).
     */
    fun projections() {
        contract.types.forEach { (name, type) ->
            if (type is TypeDecl.Projection) {
                projection(name, type)
            }
        }
    }

    private fun projection(
        name: String,
        type: TypeDecl.Projection,
    ) {
        if (lookup.circularSource(name)) {
            context.error(
                code = Code.UNRESOLVED_REFERENCE,
                message = "The sources of '$name' go round in a circle from '${type.source}', so it has no properties",
                pointer = Pointer.of(ContractKeys.TYPES, name, ContractKeys.SOURCE).text,
            )
            return
        }

        if (lookup.propertiesOf(type.source) != null) {
            paths(Pointer.of(ContractKeys.TYPES, name, ContractKeys.PROPERTIES), type)
        }
    }

    /** Checks that each path of [type] resolves on its source. */
    private fun paths(
        at: Pointer,
        type: TypeDecl.Projection,
    ) {
        type.paths.entries.forEachIndexed { index, (property, path) ->
            if (lookup.resolvePath(type.source, path) == null) {
                context.error(
                    code = Code.UNRESOLVED_REFERENCE,
                    message = "'$path' is not a property of '${type.source}'",
                    pointer = (at / if (type.listed) index else property).text,
                )
            }
        }
    }

    /** Checks that each property of each shape is a property of its source. */
    fun shapes() {
        contract.shapes.forEach { (name, shape) ->
            val sourceProperties = lookup.propertiesOf(shape.source) ?: return@forEach
            shape.properties.keys.filter { it !in sourceProperties }.forEach { property ->
                context.error(
                    code = Code.UNRESOLVED_REFERENCE,
                    message = "'$property' is not a property of '${shape.source}'",
                    pointer = Pointer.of(ContractKeys.SHAPES, name, ContractKeys.PROPERTIES, property).text,
                )
            }
        }
    }
}
