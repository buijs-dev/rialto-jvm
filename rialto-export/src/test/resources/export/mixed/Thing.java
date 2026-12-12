package example.mixed;

import dev.buijs.rialto.annotations.Entity;
import dev.buijs.rialto.annotations.Identity;
import dev.buijs.rialto.annotations.Length;
import dev.buijs.rialto.annotations.Owned;
import dev.buijs.rialto.annotations.Pattern;
import dev.buijs.rialto.annotations.Reference;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

// Java entities with properties of the Kotlin types of Identifiers.kt; Projections.kt names them in turn.

@Entity
record Thing(
    @Identity ThingId id,
    Colour colour,
    @Length(max = 280) @Nullable String note,
    @Pattern(regex = "^[A-Z]+$") @Nullable String code,
    @Nullable Amount price,
    List<@Nullable String> tags,
    Map<Colour, Integer> counts,
    @Reference @Nullable Thing parent,
    @Owned List<Part> parts
) {}

@Entity
record Part(@Identity UUID id, ZonedDateTime at) {}
