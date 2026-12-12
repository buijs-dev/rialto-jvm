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

package dev.buijs.rialto.export

import dev.buijs.rialto.core.document.LocatedDocument
import dev.buijs.rialto.core.files.ContractWriter
import dev.buijs.rialto.core.model.Contract
import tools.jackson.databind.node.ObjectNode

/**
 * The document of an exported contract. Without a base it is the model, as [ContractWriter] writes it. With one it
 * is the bundled form of the base as it is written, so with what the model does not hold: the extension keys below
 * the top level (K1.8). Only the paths of its sources are those of the exported model, and the exported types and
 * shapes are added to their sections.
 */
internal object ExportDocument {
    private const val SOURCES = "sources"
    private const val PATH = "path"

    /** The sections the export adds to. */
    private val SECTIONS = listOf("types", "shapes")

    /** The document of [contract], the model of the export into [base], or without one. */
    fun of(
        contract: Contract,
        base: LocatedDocument?,
    ): ObjectNode {
        val exported = ContractWriter.document(contract)
        val document = base?.root?.deepCopy() ?: return exported
        contract.sources.forEach { (name, source) ->
            (document.path(SOURCES).path(name) as ObjectNode).put(PATH, source.path)
        }

        return SECTIONS.fold(document) { merged, section -> merge(merged, exported, section) }
    }

    /** [document] with what [section] of [exported] holds beyond it; a section it lacks is added at its place. */
    private fun merge(
        document: ObjectNode,
        exported: ObjectNode,
        section: String,
    ): ObjectNode {
        val added = exported.path(section).properties().filterNot { (name, _) -> document.path(section).has(name) }
        if (added.isEmpty()) {
            return document
        }

        val order = exported.propertyNames().toList()
        val placed = if (document.has(section)) document else place(document, order, section)
        added.forEach { (name, node) -> (placed.path(section) as ObjectNode).set(name, node) }
        return placed
    }

    /**
     * [document] with an empty [section] after the last key that the model writes before it, by [order]: `rialto`
     * when no other.
     */
    private fun place(
        document: ObjectNode,
        order: List<String>,
        section: String,
    ): ObjectNode {
        val before = order.take(order.indexOf(section)).last(document::has)
        val placed = document.objectNode()
        document.properties().forEach { (name, node) ->
            placed.set(name, node)
            if (name == before) {
                placed.putObject(section)
            }
        }

        return placed
    }
}
