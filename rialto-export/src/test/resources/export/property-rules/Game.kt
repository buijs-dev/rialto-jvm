
package example.rules

import dev.buijs.rialto.annotations.AbsentWhen
import dev.buijs.rialto.annotations.Entity
import dev.buijs.rialto.annotations.Identity
import dev.buijs.rialto.annotations.Items
import dev.buijs.rialto.annotations.MaximumOf
import dev.buijs.rialto.annotations.MinimumOf
import dev.buijs.rialto.annotations.RequiredWhen
import dev.buijs.rialto.annotations.ValueObject
import java.time.Duration
import java.time.LocalDate
import java.util.UUID

// The types of rialto-spec/examples/contracts/valid/property-rules.yaml, annotated for export.

enum class WinCondition { score, elimination, time }

enum class ScoreType { points, goals }

@ValueObject
@JvmInline
value class PlayerCount(
    val value: Int,
)

@Entity
data class Game(
    @Identity val id: UUID,
    val winCondition: WinCondition,
    @RequiredWhen("winCondition", "score")
    @AbsentWhen(property = "winCondition", members = ["elimination", "time"])
    val scoreType: ScoreType?,
    @RequiredWhen("winCondition", "time") val timeLimit: Duration?,
    val minPlayers: PlayerCount,
    @MinimumOf("minPlayers") val maxPlayers: PlayerCount,
    @MaximumOf("endsOn") val startsOn: LocalDate?,
    @MinimumOf("startsOn") val endsOn: LocalDate?,
    @Items(maxItems = 10, uniqueItems = true) val expansions: List<String>,
    val tags: List<String>,
)
