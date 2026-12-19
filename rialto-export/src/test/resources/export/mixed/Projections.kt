
package example.mixed

import dev.buijs.rialto.annotations.Projection
import dev.buijs.rialto.annotations.Source

// Kotlin projections of the Java entity of Thing.java.

@Projection(Thing::class)
data class ThingSummary(
    val id: ThingId,
    val colour: Colour,
)

@Projection(source = Thing::class)
data class ThingCurrency(
    val id: ThingId,
    @Source("price.currency") val currency: String?,
)
