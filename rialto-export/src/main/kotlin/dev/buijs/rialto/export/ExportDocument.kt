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

import dev.buijs.rialto.core.contract.api.ContractWriter
import dev.buijs.rialto.core.document.api.LocatedDocument
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.export.ExportDocument.place
import tools.jackson.databind.node.ObjectNode

/**
 * Builds the document that is written for an exported contract.
 *
 * Without a base, the document is the exported model as [ContractWriter] writes it.
 *
 * With a base, the document is a copy of the bundled base. The copy keeps what the model does not hold, namely the
 * extension keys below the top level (K1.8). The export only replaces the paths of the sources, and adds the exported
 * types and shapes.
 */
internal object ExportDocument {
    private const val SOURCES = "sources"
    private const val PATH = "path"

    /** The sections that the export adds entries to. */
    private val SECTIONS = listOf("types", "shapes")

    /** Returns the document of the exported model [contract], built on [base] unless that is null. */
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
     * Returns [document] with the entries of [section] that only [exported] has.
     *
     * An entry that is already in [document] stays as the base writes it. When [document] lacks the whole section,
     * [place] adds it first.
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
     * Returns a copy of [document] with an empty [section] at the position where the model writes it.
     *
     * The parameter [order] lists the keys of the model in order. The section goes right after the nearest key before
     * it in [order] that [document] has. There is always such a key, because every contract has `rialto`.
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
