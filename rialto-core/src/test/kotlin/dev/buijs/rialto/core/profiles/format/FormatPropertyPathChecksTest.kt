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
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** Tests that the paths of projections and the properties of shapes exist on their source (K1.2). */
class FormatPropertyPathChecksTest {
    @TempDir
    lateinit var work: Path

    @TestFactory
    fun `each path that is not a property of its source gives K004 at its pointer`(): List<DynamicTest> =
        ShipmentExample(work).invalid(INVALID)

    @TestFactory
    fun `paths that resolve through unions, projections and collections give nothing`(): List<DynamicTest> =
        ShipmentExample(work).valid(VALID)

    @Test
    fun `projections whose sources go round in a circle give K004 at each source, also one that only reaches it`() {
        // given: CycleA and CycleB are each other's source; Outside reaches that circle without being in it
        val changes =
            mapOf(
                "/types/CycleA" to projection("CycleB", "a" to "a"),
                "/types/CycleB" to projection("CycleA", "a" to "a"),
                "/types/Outside" to projection("CycleA", "a" to "a"),
            )

        // when
        val found = ShipmentExample(work).findings(changes)

        // then
        assertThat(found).containsExactlyInAnyOrder(
            Code.UNRESOLVED_REFERENCE to "/types/CycleA/source",
            Code.UNRESOLVED_REFERENCE to "/types/CycleB/source",
            Code.UNRESOLVED_REFERENCE to "/types/Outside/source",
        )
    }

    companion object {
        private val INVALID =
            listOf(
                // A shape over a union has the identity its variants share; a projection over a projection its paths.
                ref("/shapes/Nope", shape("HandlingUnit", "seal"), "/shapes/Nope/properties/seal"),
                ref("/types/Nope", projection("ShipmentCity", "x" to "nope"), "/types/Nope/properties/x"),
                // A projection of itself has no properties at all.
                ref("/types/Nope", projection("Nope", "x" to "x"), "/types/Nope/source"),
                ref("/types/ShipmentCity/properties/city", "destination.nope"),
                ref("/types/ShipmentCity/properties/city", "destination.city.deeper"),
                // The list form is located by index.
                ref("/types/ShipmentSummary/properties/0", "nope"),
                ref("/shapes/CountShipments/properties/nope", mapOf("role" to "caller")),
                // A union of value objects shares no identity, and an enum has no properties: none to take.
                ref("/types/Nope", projection("Recipient", "n" to "name"), "/types/Nope/properties/n"),
                ref("/shapes/Nope", shape("Recipient", "name"), "/shapes/Nope/properties/name"),
                ref("/types/Nope", projection("Priority", "n" to "name"), "/types/Nope/properties/n"),
                ref("/shapes/Nope", shape("Priority", "name"), "/shapes/Nope/properties/name"),
            )

        private val VALID =
            listOf(
                mapOf("/shapes/Nope" to shape("HandlingUnit", "id")),
                mapOf("/types/Nope" to projection("ShipmentCity", "c" to "city")),
                mapOf("/types/Nope" to projection("Shipment", "q" to "lines.quantity", "t" to "tags.name")),
                // A shape that takes no property of an enum has none to resolve.
                mapOf("/shapes/Nope" to mapOf("source" to "Priority", "properties" to emptyMap<String, Any>())),
            )

        /** Returns a projection of [source] with [paths], each a property name and its path. */
        private fun projection(
            source: String,
            vararg paths: Pair<String, String>,
        ) = mapOf("kind" to "projection", "source" to source, "properties" to mapOf(*paths))

        /** Returns a shape of [source] with the one [property]. */
        private fun shape(
            source: String,
            property: String,
        ) = mapOf("source" to source, "properties" to mapOf(property to mapOf("role" to "caller")))
    }
}
