
package example.domain

import dev.buijs.rialto.annotations.Decimal
import dev.buijs.rialto.annotations.Entity
import dev.buijs.rialto.annotations.Enumeration
import dev.buijs.rialto.annotations.Identity
import dev.buijs.rialto.annotations.Length
import dev.buijs.rialto.annotations.Owned
import dev.buijs.rialto.annotations.Pattern
import dev.buijs.rialto.annotations.Projection
import dev.buijs.rialto.annotations.Reference
import dev.buijs.rialto.annotations.Source
import dev.buijs.rialto.annotations.Union
import dev.buijs.rialto.annotations.ValueObject
import dev.buijs.rialto.annotations.Variant
import java.math.BigDecimal
import java.time.ZonedDateTime
import java.util.UUID

// The types of rialto-spec/examples/contracts/valid/domain.yaml, annotated for export.

@ValueObject
@JvmInline
value class ThingId(
    val value: UUID,
)

@Enumeration(extensible = true)
sealed interface Colour {
    val wire: String

    data object Red : Colour {
        override val wire = "red"
    }

    data object Green : Colour {
        override val wire = "green"
    }

    data class Other(
        override val wire: String,
    ) : Colour
}

@ValueObject
data class Amount(
    @Decimal(precision = 10, scale = 2) val value: BigDecimal,
    @Pattern("^[A-Z]{3}$") val currency: String,
)

@Entity
data class Thing(
    @Identity val id: ThingId,
    val colour: Colour,
    @Length(maxLength = 280) val note: String?,
    @Pattern("^[A-Z]+$") val code: String?,
    val price: Amount?,
    val tags: List<String?>,
    val counts: Map<Colour, Int>,
    @Reference val parent: Thing?,
    @Owned val parts: List<Part>,
)

@Entity
data class Part(
    @Identity val id: UUID,
    val at: ZonedDateTime,
)

/** How a thing is paid. */
@Union(discriminator = "method")
sealed interface Payment

data class Card(
    val method: String,
) : Payment

data class Invoice(
    val method: String,
) : Payment

/** Nothing to pay. */
@Variant("free")
data object FreeOfCharge : Payment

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
