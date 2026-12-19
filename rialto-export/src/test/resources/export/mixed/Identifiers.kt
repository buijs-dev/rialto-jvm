
package example.mixed

import dev.buijs.rialto.annotations.Decimal
import dev.buijs.rialto.annotations.Enumeration
import dev.buijs.rialto.annotations.Pattern
import dev.buijs.rialto.annotations.ValueObject
import java.math.BigDecimal
import java.util.UUID

// The types of rialto-spec/examples/contracts/valid/domain.yaml, in Kotlin and Java: Thing.java names these.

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
