package example.mixed;

import dev.buijs.rialto.annotations.Entity;
import dev.buijs.rialto.annotations.Identity;
import dev.buijs.rialto.annotations.Length;
import dev.buijs.rialto.annotations.Owned;
import dev.buijs.rialto.annotations.Pattern;
import dev.buijs.rialto.annotations.Reference;
import org.jspecify.annotations.Nullable;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Java entities with properties of the Kotlin types of Identifiers.kt; Projections.kt names them in turn.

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
