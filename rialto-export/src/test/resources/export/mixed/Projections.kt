package example.mixed

import dev.buijs.rialto.annotations.From
import dev.buijs.rialto.annotations.Projection

// Kotlin projections of the Java entity of Thing.java.

@Projection(Thing::class)
data class ThingSummary(
    val id: ThingId,
    val colour: Colour,
)

@Projection(source = Thing::class)
data class ThingCurrency(
    val id: ThingId,
    @From("price.currency") val currency: String?,
)
