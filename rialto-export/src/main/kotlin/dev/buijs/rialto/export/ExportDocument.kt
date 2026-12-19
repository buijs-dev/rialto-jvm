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

import dev.buijs.rialto.core.api.ContractWriter
import dev.buijs.rialto.core.api.document.LocatedDocument
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.export.ExportDocument.place
import tools.jackson.databind.node.ObjectNode

/**
 * Builds the document that is written for an exported contract.
 *
 * Without a base it is the model, as [ContractWriter] writes it. With one it is the bundled form of the base as it is
 * written, so it keeps what the model does not hold: the extension keys below the top level (K1.8). Only the paths of
 * its sources are taken from the exported model, and the exported types and shapes are added to their sections.
 */
internal object ExportDocument {
    private const val SOURCES = "sources"
    private const val PATH = "path"

    /** The sections the export adds to. */
    private val SECTIONS = listOf("types", "shapes")

    /** Returns the document of [contract], the exported model, built on [base] when there is one. */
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

    /**
     * Returns [document] with the entries of [section] of [exported] that it lacks.
     *
     * An entry the base already has is kept as the base writes it. A section the base lacks is added where the model
     * writes it, see [place].
     */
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
     * Returns a copy of [document] with an empty [section] inserted at the place the model writes it.
     *
     * That is right after the last key of [document] that comes before [section] in [order], the key order of the
     * model; at the least `rialto`, which every contract has.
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
