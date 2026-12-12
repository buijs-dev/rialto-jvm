package example.mixed;

import dev.buijs.rialto.annotations.Union;
import dev.buijs.rialto.annotations.Variant;

/** How a thing is paid. */
@Union(discriminator = "method")
public sealed interface Payment permits Payment.Card, Payment.Invoice, Payment.FreeOfCharge {
    record Card(String method) implements Payment {}

    record Invoice(String method) implements Payment {}

    /** Nothing to pay. */
    @Variant("free")
    record FreeOfCharge() implements Payment {}
}
