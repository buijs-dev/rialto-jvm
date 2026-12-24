package example.domain;

import dev.buijs.rialto.annotations.Decimal;
import dev.buijs.rialto.annotations.Entity;
import dev.buijs.rialto.annotations.Enumeration;
import dev.buijs.rialto.annotations.Identity;
import dev.buijs.rialto.annotations.Length;
import dev.buijs.rialto.annotations.Owned;
import dev.buijs.rialto.annotations.Pattern;
import dev.buijs.rialto.annotations.Projection;
import dev.buijs.rialto.annotations.Reference;
import dev.buijs.rialto.annotations.Source;
import dev.buijs.rialto.annotations.Union;
import dev.buijs.rialto.annotations.ValueObject;
import dev.buijs.rialto.annotations.Variant;

import java.lang.annotation.ElementType;
import java.lang.annotation.Target;
import java.math.BigDecimal;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// The types of rialto-spec/examples/contracts/valid/domain.yaml, annotated for export in Java.

@ValueObject(wraps = true)
record ThingId(UUID value) {}

@Enumeration(extensible = true)
sealed interface Colour {
    String wire();

    record Red() implements Colour {
        @Override
        public String wire() {
            return "red";
        }
    }

    record Green() implements Colour {
        @Override
        public String wire() {
            return "green";
        }
    }

    record Other(String wire) implements Colour {}
}

@ValueObject
record Amount(
    @Decimal(precision = 10, scale = 2) BigDecimal value,
    @Pattern("^[A-Z]{3}$") String currency
) {}

@Entity
record Thing(
    @Identity ThingId id,
    Colour colour,
    @Length(maxLength = 280) @Nullable String note,
    @Pattern("^[A-Z]+$") @Nullable String code,
    @Nullable Amount price,
    List<@Nullable String> tags,
    Map<Colour, Integer> counts,
    @Reference @Nullable Thing parent,
    @Owned List<Part> parts
) {}

@Entity
record Part(@Identity UUID id, ZonedDateTime at) {}

/** How a thing is paid. */
@Union(discriminator = "method")
sealed interface Payment permits Card, Invoice, FreeOfCharge {}

record Card(String method) implements Payment {}

record Invoice(String method) implements Payment {}

/** Nothing to pay. */
@Variant("free")
record FreeOfCharge() implements Payment {}

@Projection(source = Thing.class)
record ThingSummary(ThingId id, Colour colour) {}

@Projection(source = Thing.class)
record ThingCurrency(ThingId id, @Source("price.currency") @Nullable String currency) {}

/** A component that may be absent: any annotation named Nullable, such as that of JSpecify. */
@Target(ElementType.TYPE_USE)
@interface Nullable {}
