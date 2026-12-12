package example.rules;

import dev.buijs.rialto.annotations.AbsentWhen;
import dev.buijs.rialto.annotations.Entity;
import dev.buijs.rialto.annotations.Identity;
import dev.buijs.rialto.annotations.Items;
import dev.buijs.rialto.annotations.MaximumOf;
import dev.buijs.rialto.annotations.MinimumOf;
import dev.buijs.rialto.annotations.RequiredWhen;
import dev.buijs.rialto.annotations.Value;
import java.lang.annotation.ElementType;
import java.lang.annotation.Target;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

// The types of rialto-spec/examples/contracts/valid/property-rules.yaml, annotated for export in Java.

enum WinCondition { score, elimination, time }

enum ScoreType { points, goals }

@Value(wraps = true)
record PlayerCount(int value) {}

@Entity
record Game(
    @Identity UUID id,
    WinCondition winCondition,
    @RequiredWhen(property = "winCondition", members = "score")
    @AbsentWhen(property = "winCondition", members = {"elimination", "time"})
    @Nullable ScoreType scoreType,
    @RequiredWhen(property = "winCondition", members = "time") @Nullable Duration timeLimit,
    PlayerCount minPlayers,
    @MinimumOf(property = "minPlayers") PlayerCount maxPlayers,
    @MaximumOf(property = "endsOn") @Nullable LocalDate startsOn,
    @MinimumOf(property = "startsOn") @Nullable LocalDate endsOn,
    @Items(max = 10, unique = true) List<String> expansions,
    List<String> tags
) {}

/** A component that may be absent: any annotation named Nullable, such as that of JSpecify. */
@Target(ElementType.TYPE_USE)
@interface Nullable {}
