
package example.shipment

import dev.buijs.rialto.annotations.Entity
import dev.buijs.rialto.annotations.Identity
import java.util.UUID

// The types of rialto-spec/examples/contracts/valid/jsonschema-source.yaml, annotated for export; the base holds
// the sources and the mappings.

@Entity
data class Shipment(
    @Identity val id: UUID,
    val carrier: String,
)

@Entity
data class Parcel(
    @Identity val reference: String,
)
