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

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** Tests the references of storage to types, tables and columns. */
class ReferencesStorageTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `a column is a reference to the table it belongs to`() {
        // given
        val contract = contractOf(SHIPMENT_WITH_LINES)

        // expect
        assertThat(contract.storageReferences()).containsExactly(
            nameAt(ReferenceKind.TYPE, "Shipment", "/storage/Shipment"),
            externalAt("db#shipment", "/storage/Shipment/table"),
            externalAt("db#shipment.id", "/storage/Shipment/columns/id"),
            externalAt("db#shipment.warehouse_id", "/storage/Shipment/columns/warehouse/join"),
            externalAt("db#warehouse.public_id", "/storage/Shipment/columns/warehouse/key"),
            externalAt("db#shipment.id", "/storage/Shipment/children/lines/ownerKey"),
            // The position is a column of the child's table.
            externalAt("db#line.position", "/storage/Shipment/children/lines/order"),
            nameAt(ReferenceKind.TYPE, "Line", "/storage/Line"),
            externalAt("db#line", "/storage/Line/table"),
        )
    }

    @Test
    fun `an owned child holds the key of its owner, also as the value of a map with an enum as its key`() {
        // given
        val contract = contractOf(MAP_OF_LINES)

        // expect
        assertThat(contract.storageReferences()).contains(
            externalAt("db#line.shipment_id", "/storage/Shipment/children/lines/parentKey"),
            externalAt("db#line.position", "/storage/Shipment/children/lines/order"),
        )
    }

    @Test
    fun `a projection in storage has the children of its source, under its own names`() {
        // given
        val contract = contractOf(LINES_OF_A_PROJECTION)

        // expect
        assertThat(contract.storageReferences()).containsExactly(
            nameAt(ReferenceKind.TYPE, "Overview", "/storage/Overview"),
            externalAt("db#shipment", "/storage/Overview/table"),
            externalAt("db#line.shipment_id", "/storage/Overview/children/items/parentKey"),
            externalAt("db#line.position", "/storage/Overview/children/items/order"),
            nameAt(ReferenceKind.TYPE, "Line", "/storage/Line"),
            externalAt("db#line", "/storage/Line/table"),
        )
    }

    @Test
    fun `a child whose type has no table, or is invalid, gives no columns`() {
        // given
        val contract = contractOf(CHILD_OF_TEXTS)

        // expect
        assertThat(contract.storageReferences()).containsExactly(
            nameAt(ReferenceKind.TYPE, "Shipment", "/storage/Shipment"),
            externalAt("db#shipment", "/storage/Shipment/table"),
        )
    }

    @Test
    fun `each variant of a union in storage is a type with a table`() {
        // given
        val contract = contractOf(JOINED_UNION)

        // expect
        assertThat(contract.storageReferences()).containsExactly(
            nameAt(ReferenceKind.TYPE, "Unit", "/storage/Unit"),
            externalAt("db#unit", "/storage/Unit/table"),
            externalAt("db#unit.kind", "/storage/Unit/union/discriminator"),
            nameAt(ReferenceKind.TYPE, "Pallet", "/storage/Unit/union/variants/Pallet"),
            externalAt("db#pallet", "/storage/Unit/union/variants/Pallet/table"),
            nameAt(ReferenceKind.TYPE, "Ghost", "/storage/Unit/union/variants/Ghost"),
            externalAt("nosource#x", "/storage/Unit/union/variants/Ghost/table"),
        )
    }

    @TestFactory
    fun `each table or column that does not exist gives its code at its pointer`(): List<DynamicTest> =
        ShipmentExample(work).invalid(INVALID)

    @TestFactory
    fun `storage that leaves out optional columns gives nothing`(): List<DynamicTest> =
        ShipmentExample(work).valid(VALID)

    companion object {
        /** A shipment with a plain and a joined column, and owned lines that keep their position. */
        private const val SHIPMENT_WITH_LINES = """
            types:
              Shipment: {kind: entity, identity: [id], properties: {id: {type: uuid}, lines: {type: list<Line>}}}
              Line: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
            storage:
              Shipment:
                table: db#shipment
                columns:
                  id: id
                  warehouse: {join: warehouse_id, table: db#warehouse, key: public_id}
                children:
                  lines: {ownerKey: id, order: position}
              Line:
                table: db#line
            """

        private const val MAP_OF_LINES = """
            types:
              Size: {kind: enum, members: [small]}
              Shipment: {kind: entity, identity: [id], properties: {id: {type: uuid}, lines: {type: 'map<Size, Line>'}}}
              Line: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
            storage:
              Shipment:
                table: db#shipment
                children:
                  lines: {parentKey: shipment_id, reconcile: identity, order: position}
              Size: {table: db#size}
              Line: {table: db#line}
            """

        private const val LINES_OF_A_PROJECTION = """
            types:
              Shipment: {kind: entity, identity: [id], properties: {id: {type: uuid}, lines: {type: list<Line>}}}
              Overview: {kind: projection, source: Shipment, properties: {id: id, items: lines}}
              Line: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
            storage:
              Overview:
                table: db#shipment
                children:
                  items: {parentKey: shipment_id, reconcile: identity, order: position}
              Line: {table: db#line}
            """

        private const val CHILD_OF_TEXTS = """
            types:
              Shipment:
                kind: entity
                identity: [id]
                properties: {id: {type: uuid}, tags: {type: list<string>}, wrong: {type: list<nope>}}
            storage:
              Shipment:
                table: db#shipment
                children:
                  tags: {parentKey: shipment_id, reconcile: identity}
                  wrong: {parentKey: shipment_id, reconcile: identity}
            """

        private const val JOINED_UNION = """
            types:
              Pallet: {kind: entity, identity: [id], properties: {id: {type: uuid}}}
              Unit: {kind: union, discriminator: kind, variants: {pallet: Pallet}}
            storage:
              Unit:
                table: db#unit
                union:
                  strategy: joined
                  discriminator: kind
                  variants: {Pallet: {table: db#pallet}, Ghost: {table: nosource#x}}
            """

        /** An owned list child that keeps its order in a position column. */
        private val CHILD =
            mapOf(
                "parentKey" to "shipment_id",
                "reconcile" to "identity",
                "onDelete" to "cascade",
                "order" to "position",
            )

        private val INVALID =
            listOf(
                ref(
                    pointer = "/storage/Nope",
                    value = mapOf("table" to "db#shipment"),
                ),
                external(
                    pointer = "/storage/Shipment/table",
                    value = "db#nope",
                ).copy(first = true),
                external(
                    pointer = "/storage/Shipment/columns/id",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/Shipment/columns/warehouse/join",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/Shipment/columns/warehouse/key",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/Shipment/columns/warehouse",
                    value = joinPath(column = "nope", key = "public_id"),
                    at = "/storage/Shipment/columns/warehouse/join/1/column",
                ),
                external(
                    pointer = "/storage/Shipment/columns/warehouse",
                    value = joinPath(column = "storage_id", key = "nope"),
                    at = "/storage/Shipment/columns/warehouse/key",
                ),
                external(
                    pointer = "/storage/Shipment/children/lines/order",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/Shipment/children/lines/parentKey",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/HandlingUnit/union/discriminator",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/HandlingUnit/union",
                    value = joined(variant = "Pallet", table = "db#nope"),
                    at = "/storage/HandlingUnit/union/variants/Pallet/table",
                ),
                ref(
                    pointer = "/storage/HandlingUnit/union",
                    value = joined(variant = "Nope", table = "db#handling_unit"),
                    at = "/storage/HandlingUnit/union/variants/Nope",
                ),
                external(
                    pointer = "/storage/Shipment/children/customsDeclaration/ownerKey",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/Shipment/links/tags/table",
                    value = "db#nope",
                ).copy(first = true),
                external(
                    pointer = "/storage/Shipment/links/tags/ownerKey",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/Shipment/links/tags/targetKey",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/Shipment/links/scans/ownerKey",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/Shipment/links/tags/order",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/Shipment/version",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/Shipment/storageKey",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/Carrier/delete/soft",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/Carrier/delete/by",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/DeliveryProof/blobs/file/key",
                    value = "nope",
                ),
                external(
                    pointer = "/storage/DeliveryProof/blobs/file/sha256",
                    value = "nope",
                ),
            )

        private val VALID =
            listOf(
                // The position column of a child or link whose target has no table is checked by the profile, not
                // here: a property the entity lacks, one of a scalar type, one whose type is not stored, and the
                // storage of a projection.
                mapOf(
                    "/storage/Shipment/children/nope" to CHILD,
                    "/storage/Shipment/children/note" to CHILD,
                    "/storage/Shipment/children/recipient" to CHILD,
                    "/storage/Shipment/links/nope" to mapOf("ownerKey" to "shipment_id"),
                    "/storage/ShipmentSummary/children" to mapOf("lines" to CHILD),
                ),
                // A blob needs only its key column; a soft delete only its marker.
                mapOf(
                    "/storage/DeliveryProof/blobs/file" to mapOf("store" to "proofs", "key" to "file_key"),
                    "/storage/Carrier/delete" to mapOf("soft" to "deleted_at"),
                ),
            )

        /** Returns the joined storage of a union in which [variant] has its own [table]. */
        private fun joined(
            variant: String,
            table: String,
        ) = mapOf(
            "strategy" to "joined",
            "discriminator" to "kind",
            "variants" to mapOf(variant to mapOf("table" to table)),
        )

        /**
         * Returns a join of two steps to the warehouse table.
         *
         * @param column the column of the second step
         * @param key the key of the joined table
         */
        private fun joinPath(
            column: String,
            key: String,
        ) = mapOf(
            "join" to
                listOf(
                    mapOf("column" to "warehouse_id", "table" to "db#warehouse"),
                    mapOf("column" to column, "table" to "db#warehouse"),
                ),
            "key" to key,
        )
    }
}
