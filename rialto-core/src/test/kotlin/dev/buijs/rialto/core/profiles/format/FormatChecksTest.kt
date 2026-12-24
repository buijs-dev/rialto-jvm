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

import dev.buijs.rialto.core.diagnostics.api.Code
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * Tests that the format checks run every rule over every section, in a fixed order.
 *
 * The other tests in this package cover the references of each section and the findings of each rule.
 */
class FormatChecksTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `the Shipment example, which uses the whole format, gives nothing`() {
        assertThat(ShipmentExample(work).findings(emptyMap())).isEmpty()
    }

    @Test
    fun `the findings follow the order of the sections, and within a section that of its rules`() {
        // when
        val found = ShipmentExample(work).findings(ONE_FOR_EACH_LIST)

        // then
        assertThat(found).containsExactly(
            Code.DUPLICATE_NAME to "/shapes/Address",
            Code.TYPE_EXPRESSION to "/types/Shipment/properties/rejectionReason/type",
            Code.UNRESOLVED_REFERENCE to "/types/Shipment/transitions/rules/approve/emits/0",
            Code.UNRESOLVED_REFERENCE to "/types/ShipmentCity/properties/city",
            Code.UNRESOLVED_REFERENCE to "/shapes/CreateShipment/properties/lines/shape",
            Code.UNRESOLVED_REFERENCE to "/shapes/CountShipments/properties/nope",
            Code.UNRESOLVED_REFERENCE to "/operations/cancelShipment/emits/0",
            Code.UNRESOLVED_REFERENCE to "/subscriptions/notifyWarehouse/event",
            Code.UNRESOLVED_REFERENCE to "/mappings/0/target",
            Code.SOURCE_REFERENCE to "/storage/Shipment/version",
            Code.UNRESOLVED_REFERENCE to "/views/ShipmentDetail/load",
            Code.UNRESOLVED_REFERENCE to "/views/ShipmentDetail/slots/header/context",
            Code.UNRESOLVED_REFERENCE to "/navigation/home",
            Code.UNRESOLVED_REFERENCE to "/auth/clients/web/provider",
            Code.UNRESOLVED_REFERENCE to "/sources/apiV1/successor",
        )
    }

    companion object {
        /**
         * One mistake for each list of references, type expressions or property paths that the checks go through.
         *
         * They are in the reverse of the order in which the checks report them.
         */
        private val ONE_FOR_EACH_LIST =
            mapOf(
                "/sources/apiV1/successor" to "nope",
                "/auth/clients/web/provider" to "nope",
                "/navigation/home" to "Nope",
                "/views/ShipmentDetail/slots/header/context" to "Nope",
                "/views/ShipmentDetail/load" to "nope",
                "/storage/Shipment/version" to "nope",
                "/mappings/0/target" to "Nope",
                "/subscriptions/notifyWarehouse/event" to "Nope",
                "/operations/cancelShipment/emits/0" to "Nope",
                "/shapes/CountShipments/properties/nope" to mapOf("role" to "caller"),
                "/shapes/CreateShipment/properties/lines/shape" to "Nope",
                "/types/ShipmentCity/properties/city" to "destination.nope",
                "/types/Shipment/transitions/rules/approve/emits/0" to "Nope",
                "/types/Shipment/properties/rejectionReason/type" to "decimal(2,3)",
                "/shapes/Address" to mapOf("source" to "Address", "properties" to emptyMap<String, Any>()),
            )
    }
}
