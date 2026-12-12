/**
 * Copyright (c) 2021 - 2026 Buijs Software
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */

package dev.buijs.rialto.export

import dev.buijs.rialto.annotations.Phase
import dev.buijs.rialto.annotations.RoleKind
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.core.model.Contract
import dev.buijs.rialto.core.model.Default
import dev.buijs.rialto.core.model.DefaultPhase
import dev.buijs.rialto.core.model.Info
import dev.buijs.rialto.core.model.Property
import dev.buijs.rialto.core.model.Role
import dev.buijs.rialto.core.model.Shape
import dev.buijs.rialto.core.model.ShapeProperty
import dev.buijs.rialto.core.model.TypeDecl
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.entry
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** How the annotations of one class become types and shapes, and how a mistake in them is reported (`RIALTO-E`). */
class ExportScanTest : ExportTestBase() {
    @Test
    fun `an entity, a value and their properties carry every annotation of the domain profile`() {
        // when
        val types =
            types(
                """
                /**
                 * A booking.
                 *
                 * @property id Its identity.
                 * @see Other
                 */
                @Entity(aggregateRoot = true, invariant = "checkBooking")
                data class Booking(
                    @Identity val id: UUID,
                    @Range(min = "0.5", max = "10") @Default(value = "1", phase = Phase.BUSINESS) val weight: BigDecimal,
                    @Items(min = 1, max = 3) val seats: Set<Int>,
                    @Format("email") val contact: String,
                    val extra: Map<String, Any?>,
                    val raw: JsonNode,
                    val notes: Map<UUID, String?>,
                    @Default("\"x\"", Phase.DECODE) val code: String,
                )

                @Value(invariant = "checkAddress")
                data class Address(val street: String)

                @Value
                data class Wrapped(val address: Address)
                """,
            )

        // then
        assertThat(types["Booking"]).isEqualTo(
            TypeDecl.Entity(
                identity = listOf("id"),
                aggregateRoot = true,
                invariant = "checkBooking",
                description = "A booking.",
                properties =
                    mapOf(
                        "id" to Property(type = "uuid", description = "Its identity."),
                        "weight" to
                            Property(
                                type = "decimal",
                                minimum = BigDecimal("0.5"),
                                maximum = BigDecimal("10"),
                                default = Default(ContractMapper.json.readTree("1"), DefaultPhase.BUSINESS),
                            ),
                        "seats" to Property(type = "set<int32>", minItems = 1, maxItems = 3),
                        "contact" to Property(type = "string", format = "email"),
                        "extra" to Property(type = "json"),
                        "raw" to Property(type = "json"),
                        "notes" to Property(type = "map<uuid, string?>"),
                        "code" to
                            Property(
                                type = "string",
                                default = Default(ContractMapper.json.readTree("\"x\""), DefaultPhase.DECODE),
                            ),
                    ),
            ),
        )
        assertThat(types["Address"]).isEqualTo(
            TypeDecl.Value(invariant = "checkAddress", properties = mapOf("street" to Property(type = "string"))),
        )
        assertThat(
            types["Wrapped"],
        ).isEqualTo(TypeDecl.Value(properties = mapOf("address" to Property(type = "Address"))))
    }

    @Test
    fun `an enum class is exported when annotated or referenced, also with an annotation of another tool`() {
        // when
        val types =
            types(
                """
                /** The size. */
                @Enum
                enum class Size { small, large }

                @Deprecated("old")
                enum class Mood { calm }

                @Entity
                data class Box(@Identity val id: UUID, val mood: Mood, val moods: List<Mood>)
                """,
            )

        // then
        assertThat(
            types["Size"],
        ).isEqualTo(TypeDecl.Enum(members = listOf("small", "large"), description = "The size."))
        assertThat(types["Mood"]).isEqualTo(TypeDecl.Enum(members = listOf("calm")))
    }

    @Test
    fun `a closed enum in the sealed form takes its wire values, or the object names`() {
        // when
        val types =
            types(
                """
                @Enum
                sealed interface Speed {
                    val wire: String
                    val label: String get() = wire
                    fun describe() = wire
                    companion object

                    data object SameDay : Speed

                    data object Express : Speed { override val wire = "express" }
                }
                """,
            )

        // then
        assertThat(types["Speed"]).isEqualTo(TypeDecl.Enum(members = listOf("sameDay", "express")))
    }

    @Test
    fun `a shape takes its roles and narrower constraints from its parameters`() {
        // when
        val contract =
            build(
                """
                @Entity
                data class Note(@Identity val id: UUID, val text: String, val tags: List<String>, val score: Int)

                /** A note as typed in. */
                @Shape(source = Note::class, partial = true)
                data class NoteInput(
                    @Role(RoleKind.APPLICATION, provider = "newNoteId") val id: UUID,
                    @Length(min = 1, max = 80) @Pattern("^[a-z]+$") @Format("hostname") val text: String,
                    @Items(max = 5, unique = true) val tags: List<String>,
                    @Range(max = "9") @Role(value = RoleKind.DERIVED) val score: Int,
                )

                @Shape(Note::class)
                data class NoteView(val text: String)
                """,
            ).valueOrFail()

        // then
        assertThat(contract.shapes).containsExactlyEntriesOf(
            mapOf(
                "NoteInput" to
                    Shape(
                        source = "Note",
                        partial = true,
                        description = "A note as typed in.",
                        properties =
                            mapOf(
                                "id" to ShapeProperty(role = Role.APPLICATION, provider = "newNoteId"),
                                "text" to
                                    ShapeProperty(
                                        role = Role.CALLER,
                                        minLength = 1,
                                        maxLength = 80,
                                        pattern = "^[a-z]+$",
                                        format = "hostname",
                                    ),
                                "tags" to ShapeProperty(role = Role.CALLER, maxItems = 5, uniqueItems = true),
                                "score" to ShapeProperty(role = Role.DERIVED, maximum = BigDecimal("9")),
                            ),
                    ),
                "NoteView" to Shape(source = "Note", properties = mapOf("text" to ShapeProperty(role = Role.CALLER))),
            ),
        )
    }

    @Test
    fun `a union of entities keeps its variants as they are exported`() {
        // when
        val types =
            types(
                """
                @Union("kind")
                sealed class Vehicle

                @Entity
                data class Car(@Identity val id: UUID) : Vehicle()

                @Variant(value = "bike")
                @Entity
                data class Bicycle(@Identity val id: UUID) : Vehicle()
                """,
            )

        // then
        assertThat(types["Vehicle"]).isEqualTo(TypeDecl.Union("kind", mapOf("car" to "Car", "bike" to "Bicycle")))
        assertThat(types["Car"]).isInstanceOf(TypeDecl.Entity::class.java)
    }

    @Test
    fun `a Kotlin type without a contract type is reported, also inside a collection`() {
        // expect
        assertThat(
            findings(
                """
                @Value
                data class Odd(
                    val thread: Thread,
                    val threads: List<Thread>,
                    val byThread: Map<Thread, String>,
                    val toThread: Map<String, Thread>,
                    val box: Optional<String>,
                    val things: Set<Thread>,
                )
                """,
            ),
        ).containsExactly(
            "RIALTO-E001 Odd.thread: the type 'Thread' has no contract type",
            "RIALTO-E001 Odd.threads: the type 'List<Thread>' has no contract type",
            "RIALTO-E001 Odd.byThread: the type 'Map<Thread,String>' has no contract type",
            "RIALTO-E001 Odd.toThread: the type 'Map<String,Thread>' has no contract type",
            "RIALTO-E001 Odd.box: the type 'Optional<String>' has no contract type",
            "RIALTO-E001 Odd.things: the type 'Set<Thread>' has no contract type",
        )
    }

    @Test
    fun `an argument without a default that is missing is reported by its name`() {
        // expect
        assertThat(findings(MISSING_ARGUMENTS)).containsExactly(
            "RIALTO-E003 Odd.amount: @Decimal needs the argument scale",
            "RIALTO-E003 Odd.price: @Decimal needs the argument precision",
            "RIALTO-E003 Odd.noPhase: @Default needs the argument phase",
            "RIALTO-E003 Odd.noValue: @Default needs the argument value",
            "RIALTO-E003 Odd.other: @AbsentWhen needs the argument property",
            "RIALTO-E003 ThingInput.other: @Role needs the argument value",
            "RIALTO-E003 Nothing: @Union needs the argument discriminator",
            "RIALTO-E003 Summary: @Projection needs the argument source",
            "RIALTO-E003 Loose: @Shape needs the argument source",
        )
    }

    @Test
    fun `an argument that is no value of its parameter is reported`() {
        // expect
        assertThat(
            findings(
                """
                @Value
                data class Odd(
                    @Length(max = MAX) val name: String,
                    @Range(min = "low") val score: Int,
                )
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Odd.name: @Length(max = MAX) is not a literal or a constant of the sources",
            "RIALTO-E003 Odd.score: @Range(min = \"low\") is not a number",
        )
    }

    @Test
    fun `a default needs a value in JSON, which blank text is not, and a phase`() {
        // expect
        assertThat(
            findings(
                """
                @Value
                data class Odd(
                    @Default(value = "{", phase = Phase.BUSINESS) val json: String,
                    @Default(value = " ", phase = Phase.DECODE) val blank: Int?,
                    @Default(value = "", phase = Phase.DECODE) val empty: Int,
                    @Default(value = "1", phase = Phase.LATER) val late: Int,
                    @Default(value = "1", phase = "DECODE") val text: Int,
                )
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Odd.json: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 Odd.blank: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 Odd.empty: @Default(value = \"\") is empty",
            "RIALTO-E003 Odd.late: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 Odd.text: @Default needs a value in JSON and a phase: $PHASES",
        )
    }

    @Test
    fun `a role is an entry of RoleKind`() {
        // expect
        assertThat(
            findings(
                """
                @Entity
                data class Thing(@Identity val id: UUID, val name: String)

                @Shape(Thing::class)
                data class ThingInput(
                    @Role(RoleKind.ACTOR) val id: UUID,
                    @Role("APPLICATION") val name: String,
                )
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 ThingInput.id: @Role needs a role: $ROLES",
            "RIALTO-E003 ThingInput.name: @Role needs a role: $ROLES",
        )
    }

    @Test
    fun `a rule of presence needs at least one member`() {
        // expect
        assertThat(
            findings(
                """
                @Value
                data class Odd(
                    @RequiredWhen("kind") val maybe: String?,
                    @AbsentWhen(property = "kind", members = []) val none: String?,
                )
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Odd.maybe: @RequiredWhen needs at least one member",
            "RIALTO-E003 Odd.none: @AbsentWhen needs at least one member",
        )
    }

    @Test
    fun `@Enum needs an enum class or the sealed form, and an enum class holds no unknown value`() {
        // expect
        assertThat(
            findings("@Enum\ndata class NotAnEnum(val id: UUID)\n\n@Enum(extensible = true)\nenum class Open { a }"),
        ).containsExactly(
            "RIALTO-E003 @Enum on NotAnEnum needs an enum class or a sealed interface of data objects",
            "RIALTO-E003 @Enum(extensible = true) on enum class Open: an enum class cannot hold an unknown value",
        )
    }

    @Test
    fun `a union needs two subtypes and a shape an exported source`() {
        // expect
        assertThat(
            findings(
                """
                @Union("kind")
                sealed interface Lonely

                data class Only(val kind: String) : Lonely

                @Union("kind")
                sealed interface Empty

                @Shape(Unknown::class)
                data class Input(val id: UUID)
                """,
            ),
        ).containsExactly(
            "RIALTO-E004 Union Lonely needs at least two subtypes",
            "RIALTO-E004 Union Empty needs at least two subtypes",
            "RIALTO-E004 @Shape on Input: 'Unknown' is not an exported type or a type of the base",
        )
    }

    @Test
    fun `an extensible enum in the sealed form exports its wire values and needs exactly one Other`() {
        // given
        val valid =
            """
            @Enum(extensible = true)
            sealed interface Priority {
                val wire: String
                data object Standard : Priority { override val wire = "standard" }
                data class Other(override val wire: String) : Priority
            }

            @Enum(extensible = true)
            sealed interface Qualified {
                data object A : Qualified
                data class Other(override val wire: kotlin.String) : Qualified
            }
            """

        // expect
        assertThat(types(valid)["Priority"]).isEqualTo(TypeDecl.Enum(members = listOf("standard"), extensible = true))
        assertThat(types(valid)["Qualified"]).isEqualTo(TypeDecl.Enum(members = listOf("a"), extensible = true))
        assertThat(
            findings(
                """
                @Enum(extensible = true)
                sealed interface NoOther {
                    data object A : NoOther
                }

                @Enum(extensible = true)
                sealed interface TwoOthers {
                    data object A : TwoOthers
                    data class Other(override val wire: String) : TwoOthers
                    data class Another(override val wire: String) : TwoOthers
                }

                @Enum(extensible = true)
                sealed interface Misnamed {
                    data object A : Misnamed
                    data class Unknown(override val wire: String, val extra: Int) : Misnamed
                }

                @Enum
                sealed interface Closed {
                    data object A : Closed
                    data class Other(override val wire: String) : Closed
                }

                @Enum(extensible = true)
                sealed interface Bare {
                    data object A : Bare
                    data class Other : Bare
                }

                @Enum(extensible = true)
                sealed interface Absent {
                    data object A : Absent
                    data class Other(override val wire: String?) : Absent
                }

                @Enum(extensible = true)
                sealed interface Numbered {
                    data object A : Numbered
                    data class Other(val wire: Int) : Numbered
                }
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 @Enum(extensible = true) on NoOther needs data class Other(override val wire: String) for an unknown value",
            "RIALTO-E003 TwoOthers: exactly one data class, Other, holds an unknown value",
            "RIALTO-E003 Misnamed.Unknown: the data class for an unknown value is named Other",
            "RIALTO-E003 Misnamed.Unknown: needs exactly one property, wire: String",
            "RIALTO-E003 Closed.Other: a data class holds an unknown value, which only @Enum(extensible = true) allows",
            "RIALTO-E003 Bare.Other: needs exactly one property, wire: String",
            "RIALTO-E003 Absent.Other: needs exactly one property, wire: String",
            "RIALTO-E003 Numbered.Other: needs exactly one property, wire: String",
        )
    }

    @Test
    fun `an enum in the sealed form reports members it cannot read`() {
        // expect
        assertThat(
            findings(
                """
                @Enum
                sealed interface Empty

                @Enum
                sealed interface Computed {
                    data object A : Computed { override val wire = name() }
                    data object B : Computed { override val wire = "same" }
                    data object C : Computed { override val wire = "same" }
                    class Nested
                    data object Helpers
                }

                @Enum
                sealed interface Scattered {
                    data object A : Scattered
                }

                data object Outside : Scattered
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 @Enum on Empty needs at least one data object member",
            "RIALTO-E003 Computed.Nested: only data objects and data class Other that implement Computed belong in " +
                "the body of an enum",
            "RIALTO-E003 Computed.Helpers: only data objects and data class Other that implement Computed belong in " +
                "the body of an enum",
            "RIALTO-E003 Computed.A: wire is not a string literal",
            "RIALTO-E003 Computed: B and C have the same wire value 'same'",
            "RIALTO-E003 Outside implements Scattered outside its body; nest the members in it",
        )
    }

    @Test
    fun `a type in both the code and the base is reported at its class`() {
        // given
        val base =
            Contract(
                rialto = "1.0.0",
                info = Info("base", "1.0.0"),
                types = mapOf("Thing" to TypeDecl.Enum(members = listOf("a"))),
            )

        // when
        val outcome = build("@Value\ndata class Thing(val id: UUID)", base = base)

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.message} ${it.location.line}" })
            .containsExactly(
                "RIALTO-E002 'Thing' is exported from code and declared under types in the base contract 15",
            )
    }

    @Test
    fun `without a base the contract has a name and a version of its own`() {
        // expect
        assertThat(
            build("@Value\ndata class Thing(val id: UUID)").valueOrFail().info,
        ).isEqualTo(Info("exported", "0.1.0"))
    }

    @Test
    fun `an enum as a map key, wrappers with modifiers, value variants and nested enums`() {
        // when
        val types =
            types(
                """
                /** @property v The value. */
                @Value
                internal
                value class Code(val v: String)

                @Value
                data class Matrix(val cells: Map<Holder.Level, Int>, val level: Holder.Level, val f: String)

                object Holder {
                    enum class Level { low }
                }

                @Union("kind")
                sealed interface Shape

                @Value
                data class Circle(val r: Int) : Shape

                @Value
                data class Square(val side: Int) : Shape
                """,
            )

        // then
        assertThat(types["Code"]).isEqualTo(TypeDecl.Value(wraps = "string"))
        assertThat(types["Matrix"]).isEqualTo(
            TypeDecl.Value(
                properties =
                    mapOf(
                        "cells" to Property(type = "map<Level, int32>"),
                        "level" to Property(type = "Level"),
                        "f" to Property(type = "string"),
                    ),
            ),
        )
        assertThat(types["Level"]).isEqualTo(TypeDecl.Enum(members = listOf("low")))
        assertThat(types["Shape"]).isEqualTo(TypeDecl.Union("kind", mapOf("circle" to "Circle", "square" to "Square")))
    }

    @Test
    fun `an annotation is checked against its declaration, as Kotlin checks it`() {
        // when
        val diagnostics = build(SIGNATURES).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E003 Order: @Entity has no argument aggregate",
            "RIALTO-E003 Order.id: @Identity has no argument at position 1",
            "RIALTO-E003 Checked.a: @Length has no argument maximum",
            "RIALTO-E003 Checked.b: @Pattern has no argument at position 2",
            "RIALTO-E003 Checked.c: @Length has min twice",
            "RIALTO-E003 Checked.d: @Length is written twice, but it is not repeatable",
            "RIALTO-E003 Checked.e: @Pattern needs the argument regex",
            "RIALTO-E003 Checked.g: @RequiredWhen has members twice",
        )
        assertThat(diagnostics.mapNotNull { it.hint }.distinct()).containsExactly(
            "It is declared as @Entity(aggregateRoot = …, invariant = …)",
            "It is declared as @Identity()",
            "It is declared as @Length(min = …, max = …)",
            "It is declared as @Pattern(regex)",
            "It is declared as @RequiredWhen(property, vararg members)",
        )
    }

    @Test
    fun `an empty argument without a default is reported, as it has no value`() {
        // expect
        assertThat(findings(EMPTY)).containsExactly(
            "RIALTO-E003 Empty.a: @Pattern(regex = \"\") is empty",
            "RIALTO-E003 Empty.b: @Format(name = \"\") is empty",
            "RIALTO-E003 Empty.c: @MinimumOf(property = \"\") is empty",
            "RIALTO-E003 Empty.d: @MaximumOf(property = \"\") is empty",
            "RIALTO-E003 Empty.e: @RequiredWhen(property = \"\") is empty",
            "RIALTO-E003 Empty.f: @AbsentWhen(members = [\"x\",\"\"]) holds an empty string",
            "RIALTO-E003 Summary.a: @From(path = \"\") is empty",
            "RIALTO-E003 Nameless: @Union(discriminator = \"\") is empty",
            "RIALTO-E003 Card: @Variant(value = \"\") is empty",
        )
    }

    @Test
    fun `an annotation that a wildcard import does not bring from Rialto is another's`() {
        // when
        val outcome = build(FOREIGN)

        // then
        assertThat(outcome.diagnostics).isEmpty()
        assertThat(outcome.valueOrFail().types.keys).containsExactly("Id")
    }

    @Test
    fun `a source that is not a class literal is reported`() {
        // expect
        assertThat(findings(CLASS_LITERALS)).containsExactly(
            "RIALTO-E003 Summary: @Projection(source = \"Thing\") is not a class literal",
            "RIALTO-E003 Input: @Shape(source = 1) is not a class literal",
        )
    }

    @Test
    fun `a rule names its property by name and its members by position`() {
        // when
        val types = types("@Value\ndata class Rule(@AbsentWhen(property = \"kind\", \"a\", \"b\") val x: String?)")

        // then
        assertThat(types["Rule"]?.declared?.get("x")?.absentWhen).isEqualTo(mapOf("kind" to listOf("a", "b")))
    }

    @Test
    fun `a rule spreads an array of members with the spread operator`() {
        // when
        val rule = types(SPREAD)["Rule"]?.declared

        // then
        assertThat(rule?.get("tracking")?.requiredWhen).isEqualTo(mapOf("status" to listOf("shipped", "delivered")))
        assertThat(rule?.get("closedAt")?.absentWhen).isEqualTo(mapOf("status" to listOf("open", "draft")))
    }

    @Test
    fun `a member of a sealed enum in another file is reported in that file, at its line`() {
        // expect
        assertThat(
            build(
                kotlin = "@Enum\nsealed interface Spread {\n    data object A : Spread\n}",
                other = "// 14\n// 15\ndata object B : Spread",
            ).diagnostics.map { "${it.location} ${it.message}" },
        ).containsExactly("Other.kt:16:1 B implements Spread outside its body; nest the members in it")
    }

    @Test
    fun `an enum only referenced, and also in the base, is reported at the enum class`() {
        // given
        val base =
            Contract(
                rialto = "1.0.0",
                info = Info("base", "1.0.0"),
                types = mapOf("Mood" to TypeDecl.Enum(members = listOf("a"))),
            )

        // when
        val outcome = build("enum class Mood { calm }\n@Value\ndata class Box(val mood: Mood)", base = base)

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.location}" }).containsExactly("RIALTO-E002 Types.kt:14:1")
    }

    @Test
    fun `a shape in both the code and the base is reported at its class`() {
        // given
        val base =
            Contract(
                rialto = "1.0.0",
                info = Info("base", "1.0.0"),
                shapes = mapOf("NewThing" to Shape(source = "Thing")),
            )

        // when
        val outcome = build(SHAPE_IN_BASE, base = base)

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.location} ${it.message}" }).containsExactly(
            "RIALTO-E002 Types.kt:18:1 'NewThing' is exported from code and declared under shapes in the base contract",
        )
    }

    @Test
    fun `a name that two classes export is reported at the second, with the first`() {
        // when
        val diagnostics = buildFiles(TWO_PACKAGES).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.location} ${it.message}" }).containsExactly(
            "RIALTO-E002 Shipping.kt:6:1 'Address' is exported as a type by two classes, here and at Billing.kt:6:1",
            "RIALTO-E002 Shipping.kt:11:1 'Status' is exported as a type by two classes, here and at Billing.kt:11:1",
            "RIALTO-E002 Shipping.kt:9:1 'NewAddress' is exported as a shape by two classes, here and at Billing.kt:9:1",
        )
        assertThat(diagnostics.map { it.hint }.distinct()).containsExactly(
            "The contract names a type by its simple name: rename one of them",
            "The contract names a shape by its simple name: rename one of them",
        )
    }

    @Test
    fun `a class exports one type, and a union one variant per discriminator value`() {
        // expect
        assertThat(findings(ONE_OF_EACH)).containsExactly(
            "RIALTO-E003 Both: @Entity and @Value exclude each other: a class exports one type or shape",
            "RIALTO-E003 Payment: Card and CreditCard have the same discriminator value 'card'",
        )
    }

    @Test
    fun `an annotation goes only where the contract holds it`() {
        // when
        val diagnostics = build(PLACES).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E003 Mood: @Entity does not go on an enum class or a Java enum",
            "RIALTO-E003 Card: @Union does not go on a variant of a union",
            "RIALTO-E003 Gold: @Variant does not go on a member of an enum in the sealed form",
            "RIALTO-E003 Both: @Entity and @Shape exclude each other: a class exports one type or shape",
            "RIALTO-E003 Order.total: @From does not go on a property of an entity",
            "RIALTO-E003 Line.id: @Identity does not go on a property of a value",
            "RIALTO-E003 Line.quantity: @Role does not go on a property of a value",
            "RIALTO-E003 Line.code: @Decimal is for a BigDecimal, not for 'String'",
            "RIALTO-E003 Line.amounts: @Decimal is for a BigDecimal, not for 'List<BigDecimal>'",
            "RIALTO-E003 Email.value: @Length does not go on the property of a wrapper",
            "RIALTO-E003 OrderView.id: @Length does not go on a property of a projection",
            "RIALTO-E003 OrderInput.total: @Default does not go on a property of a shape",
            "RIALTO-E003 Plain.a: @Length does not go on a parameter of another class",
            "RIALTO-E003 Plain.b: @Decimal does not go on a parameter of another class",
            "RIALTO-E003 Size.code: @Length does not go on a parameter of another class",
        )
        assertThat(diagnostics.mapNotNull { it.hint }.distinct()).containsExactly(
            "An enum class or a Java enum takes @Enum",
            "A variant of a union takes @Entity, @Value and @Variant",
            "A member of an enum in the sealed form takes no annotation of Rialto",
            "A property of an entity takes " + PROPERTY.replace("@Owned", "@Identity, @Owned"),
            "A property of a value takes $PROPERTY",
            "Declare it as a BigDecimal, or take @Decimal off",
            "The property of a wrapper takes @Decimal",
            "A property of a projection takes @From",
            "A property of a shape takes @Role, @Length, @Range, @Items, @Pattern and @Format",
            "A parameter of another class takes no annotation of Rialto",
        )
    }

    @Test
    fun `a class the order of the sources puts first is placed as one put last`() {
        // when
        val first = findings("$CARD\n\n$PAY")
        val last = findings("$PAY\n\n$CARD")

        // then
        assertThat(first).containsExactly("RIALTO-E003 Card: @Union does not go on a variant of a union")
        assertThat(last).isEqualTo(first)
    }

    @Test
    fun `a variant is an entity or a value, and one of two unions is checked once`() {
        // expect
        assertThat(findings(TWO_UNIONS)).containsExactly(
            "RIALTO-E003 X.id: @Identity does not go on a property of a value",
            "RIALTO-E003 Coin, a variant of A, is an enum class: a variant is an entity or a value",
        )
    }

    @Test
    fun `@Enum through the wildcard import alone is the built-in Enum of Kotlin`() {
        // when
        val diagnostic =
            buildFiles(
                mapOf(
                    "Types.kt" to
                        "package example\n\nimport dev.buijs.rialto.annotations.*\n\n@Enum\nenum class Size { S }\n",
                ),
            ).diagnostics.single()

        // then
        assertThat("${diagnostic.id} ${diagnostic.location} ${diagnostic.message}").isEqualTo(
            "RIALTO-E003 Types.kt:6:1 Size: @Enum is the built-in class Enum of Kotlin, which goes before an import with *",
        )
        assertThat(diagnostic.hint).isEqualTo("Import dev.buijs.rialto.annotations.Enum by its name")
    }

    @Test
    fun `a built-in class of Kotlin goes before a class of the sources imported with a wildcard`() {
        // when
        val types = buildFiles(BUILT_IN).valueOrFail().types

        // then
        assertThat(types).containsExactlyEntriesOf(
            mapOf("Name" to TypeDecl.Value(properties = mapOf("text" to Property(type = "string")))),
        )
    }

    @Test
    fun `collections do not nest, and a map key is a scalar of the contract or an enum`() {
        // when
        val diagnostics = build(NESTED).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E001 Nested.grid: the type 'List<List<String>>' has no contract type",
            "RIALTO-E001 Nested.index: the type 'Map<String,Map<String,Int>>' has no contract type",
            "RIALTO-E001 Nested.rows: the type 'Set<Map<UUID,Int>>' has no contract type",
            "RIALTO-E001 Nested.byFlag: the type 'Map<Boolean,Int>' has no contract type",
            "RIALTO-E001 Nested.byMoney: the type 'Map<Money,Int>' has no contract type",
            "RIALTO-E001 Nested.byCode: the type 'Map<Code,Int>' has no contract type",
            "RIALTO-E001 Nested.byMaybe: the type 'Map<String?,Int>' has no contract type",
        )
        assertThat(diagnostics.map { it.hint }).containsExactly(
            NESTED_HINT,
            NESTED_HINT,
            NESTED_HINT,
            KEY_HINT,
            KEY_HINT,
            KEY_HINT,
            KEY_HINT,
        )
    }

    @Test
    fun `a map key is a string, uuid, int32, int64 or date, or an enum, also one of the base`() {
        // when
        val keys = types(KEYS)["Keys"] as TypeDecl.Value
        val base = Contract(rialto = "1.0.0", info = Info("base", "1.0.0"), types = BASE_KEYS)
        val priced = build("@Value\ndata class Priced(val byLevel: Map<Level, Int>)", base).valueOrFail()
        val unfit = build("@Value\ndata class Priced(val byPrice: Map<Price, Int>)", base).diagnostics

        // then
        assertThat(keys.properties.mapValues { it.value.type }).containsExactly(
            entry("byStatus", "map<Status, int32>"),
            entry("byTier", "map<Tier, int32>"),
            entry("byDay", "map<date, int64>"),
            entry("documents", "list<json>"),
        )
        assertThat((priced.types["Priced"] as TypeDecl.Value).properties.getValue("byLevel").type)
            .isEqualTo("map<Level, int32>")
        assertThat(unfit.map { "${it.id} ${it.message} | ${it.hint}" }).containsExactly(
            "RIALTO-E001 Priced.byPrice: the type 'Map<Price,Int>' has no contract type | $KEY_HINT",
        )
    }

    @Test
    fun `an entity has an identity, a projection an exported source, a value class one scalar, a variant values`() {
        // expect
        assertThat(findings(RULES)).containsExactly(
            "RIALTO-E003 @Entity on Anonymous needs a property with @Identity, as an entity has an identity",
            "RIALTO-E004 @Projection on PlainView: 'example.Plain' is not an exported type or a type of the base",
            "RIALTO-E003 value class Home wraps 'Address', which is no scalar",
            "RIALTO-E003 value class Tags wraps 'List<String>', which is no scalar",
            "RIALTO-E003 Voucher, a variant of Payment, is sealed: a variant has values of its own",
            "RIALTO-E003 Coupon, a variant of Payment, is abstract: a variant has values of its own",
            "RIALTO-E003 @Value on Base needs a class with values of its own: it is abstract",
            "RIALTO-E003 Amounts.a: @Decimal(precision = -5, scale = 2) is no decimal(p,s): $DECIMAL",
            "RIALTO-E003 Amounts.b: @Decimal(precision = 39, scale = 0) is no decimal(p,s): $DECIMAL",
            "RIALTO-E003 Amounts.c: @Decimal(precision = 2, scale = 3) is no decimal(p,s): $DECIMAL",
            "RIALTO-E003 Amounts.d: @Decimal(precision = 5, scale = -1) is no decimal(p,s): $DECIMAL",
        )
    }

    @Test
    fun `a shape or projection declares the type and nullability its source has`() {
        // when
        val diagnostics = build(DERIVED).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E001 PatchOrder.note: the type 'java.util.Optional<String>' has no contract type",
            "RIALTO-E003 Roles.id: @Role(APPLICATION) needs a provider: the application supplies the value",
            "RIALTO-E003 Roles.code: @Role(CALLER) has a provider, which only APPLICATION has",
            "RIALTO-E003 OrderView.city is never null, where Order.destination.city may be null",
            "RIALTO-E003 OrderView.town: the path destination.town ends at no property of Order",
            "RIALTO-E003 OrderView.code may be null, where Order.code may not",
            "RIALTO-E003 OrderView.total: its type is int64, where Order.total is decimal(10,2)",
            "RIALTO-E003 NewOrder.code: its type is int32, where Order.code is string",
            "RIALTO-E003 NewOrder.lines may be null, where Order.lines may not, unless the shape is partial",
            "RIALTO-E003 NewOrder.bogus: Order has no property bogus",
        )
        assertThat(diagnostics.mapNotNull { it.hint }).containsExactly(
            "A value that may be absent has a nullable type, such as String?",
            "Declare it as nullable",
            "Name a property of Order, or a path to one with @From",
            "Declare it as never null",
            "Declare it with the type of Order.total",
            "Declare it with the type of Order.code",
            "Declare it as never null, or make the shape partial",
            "A shape holds properties of its source: take it out, or add it to Order",
        )
    }

    @Test
    fun `a second class of the name of a projection is reported, and held against no source`() {
        // expect
        assertThat(buildFiles(TWO_VIEWS).diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E002 'OrderView' is exported as a type by two classes, here and at Billing.kt:10:1",
        )
    }

    @Test
    fun `projections whose sources go round in a circle are reported, and what only reaches the circle is not`() {
        // when
        val diagnostics = build(CIRCLE).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E004 @Projection on Cycle1: its sources go round in a circle, Cycle1 → Cycle2 → Cycle1",
            "RIALTO-E004 @Projection on Cycle2: its sources go round in a circle, Cycle2 → Cycle1 → Cycle2",
        )
    }

    @Test
    fun `a property taken of a union of values or of an enum, which have none, is reported`() {
        // when
        val diagnostics = build(NO_PROPERTIES).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E003 PayView.n: the path n ends at no property of Pay",
            "RIALTO-E003 LevelView.n: the path n ends at no property of Level",
            "RIALTO-E003 NewPay.n: Pay has no property n",
            "RIALTO-E003 NewLevel.n: Level has no property n",
        )
    }

    @Test
    fun `a count of -1 is no bound, and one below it is reported`() {
        // when
        val types =
            types(
                """
                @Value
                data class Name(
                    @Length(-1, 80) val text: String,
                    @Items(min = -1, max = 3) val tags: List<String>,
                    @Length(max = -1) val free: String,
                    @Decimal(5, 2) val amount: BigDecimal,
                )
                """,
            )

        // then
        assertThat(types["Name"]).isEqualTo(
            TypeDecl.Value(
                properties =
                    mapOf(
                        "text" to Property(type = "string", maxLength = 80),
                        "tags" to Property(type = "list<string>", maxItems = 3),
                        "free" to Property(type = "string"),
                        "amount" to Property(type = "decimal(5,2)"),
                    ),
            ),
        )
        assertThat(findings("@Value\ndata class Odd(@Length(min = -2) val name: String)"))
            .containsExactly("RIALTO-E003 Odd.name: @Length(min = -2) is not a count: 0 or more, or -1 for no bound")
    }

    @Test
    fun `an annotation is the one its file imports, by name, by alias or with a wildcard`() {
        // when
        val types =
            buildFiles(mapOf("Jpa.kt" to JPA, "Bare.kt" to BARE, "Aliased.kt" to ALIASED)).valueOrFail().types

        // then: an explicit import comes before a wildcard, and without an import a name is not Rialto's
        assertThat(types).containsOnlyKeys("Money")
        assertThat(types["Money"]).isEqualTo(
            TypeDecl.Value(properties = mapOf("currency" to Property(type = "string", maxLength = 3))),
        )
    }

    @Test
    fun `an argument may be a constant of the sources, or an expression of constants`() {
        // when
        val types =
            build(
                kotlin =
                    """
                    const val EMAIL = "^.+@.+$"
                    const val MAX = 80

                    object Limits {
                        const val CODE = 3
                    }

                    @Value
                    data class Contact(
                        @Pattern(EMAIL) @Length(max = MAX) val email: String,
                        @Length(Limits.CODE, Limits.CODE) val code: String,
                        @Pattern("^" + "[a-z]+" + "$") val tag: String,
                        @Length(max = NAME) val name: String,
                    )
                    """,
                other = "const val NAME = 40",
            ).valueOrFail().types

        // then
        assertThat(types["Contact"]).isEqualTo(
            TypeDecl.Value(
                properties =
                    mapOf(
                        "email" to Property(type = "string", maxLength = 80, pattern = "^.+@.+$"),
                        "code" to Property(type = "string", minLength = 3, maxLength = 3),
                        "tag" to Property(type = "string", pattern = "^[a-z]+$"),
                        "name" to Property(type = "string", maxLength = 40),
                    ),
            ),
        )
        assertThat(findings("@Value\ndata class Odd(@Pattern(UNKNOWN) val text: String)")).containsExactly(
            "RIALTO-E003 Odd.text: @Pattern(regex = UNKNOWN) is not a literal or a constant of the sources",
        )
    }

    @Test
    fun `a property may name a type of the base or a variant of a union`() {
        // given
        val base =
            Contract(
                rialto = "1.0.0",
                info = Info("base", "1.0.0"),
                types = mapOf("Address" to TypeDecl.Value(properties = mapOf("street" to Property(type = "string")))),
            )

        // when
        val types =
            build(
                kotlin =
                    """
                    @Union("kind")
                    sealed interface Payment

                    data class Card(val number: String) : Payment

                    data class Cash(val amount: Int) : Payment

                    @Value
                    data class Receipt(val card: Card, val address: Address)
                    """,
                base = base,
            ).valueOrFail().types

        // then
        assertThat(types["Receipt"]).isEqualTo(
            TypeDecl.Value(
                properties = mapOf("card" to Property(type = "Card"), "address" to Property(type = "Address")),
            ),
        )
    }

    @Test
    fun `a class with only the annotations of other tools has no contract type`() {
        // expect
        assertThat(
            findings(
                """
                @Deprecated("old")
                data class Tag(val label: String)

                @Value
                data class Post(val tag: Tag)
                """,
            ),
        ).containsExactly("RIALTO-E001 Post.tag: the type 'Tag' has no contract type")
    }

    @Test
    fun `a collection with the wrong number of type arguments has no contract type`() {
        // expect
        assertThat(findings("@Value\ndata class Bad(val a: Map<String>, val b: List<String, Int>)")).containsExactly(
            "RIALTO-E001 Bad.a: the type 'Map<String>' has no contract type",
            "RIALTO-E001 Bad.b: the type 'List<String,Int>' has no contract type",
        )
        assertThat(types("@Value\ndata class Loose(val byNumber: Map<Int, Any?>)")["Loose"]).isEqualTo(
            TypeDecl.Value(properties = mapOf("byNumber" to Property(type = "map<int32, json?>"))),
        )
    }

    @Test
    fun `a class without a primary constructor is reported, and an object has no properties`() {
        // expect
        assertThat(
            findings(
                """
                @Entity
                class NoEntity

                @Value
                interface NoValue

                @Projection(Thing::class)
                class NoProjection

                @Shape(Thing::class)
                class NoShape

                @Entity
                data class Thing(@Identity val id: UUID)

                @Enum
                interface Plain
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 @Entity on NoEntity needs a primary constructor: its parameters are the properties",
            "RIALTO-E003 @Value on NoValue needs a primary constructor: its parameters are the properties",
            "RIALTO-E003 @Projection on NoProjection needs a primary constructor: its parameters are the properties",
            "RIALTO-E003 @Enum on Plain needs an enum class or a sealed interface of data objects",
            "RIALTO-E003 @Shape on NoShape needs a primary constructor: its parameters are the properties",
        )
        assertThat(types("@Value\nobject Empty")["Empty"]).isEqualTo(TypeDecl.Value(properties = emptyMap()))
    }

    @Test
    fun `an argument of the wrong kind is reported, at the class or at its property`() {
        // expect
        assertThat(findings(WRONG_KINDS)).containsExactly(
            "RIALTO-E003 Summary.id: @From(path = UNKNOWN) is not a literal or a constant of the sources",
            "RIALTO-E003 Mood: @Enum(extensible = 1) is not true or false",
            "RIALTO-E003 Thing: @Entity(aggregateRoot = \"yes\") is not true or false",
            "RIALTO-E003 Thing.name: @Length(max = \"80\") is not a count: 0 or more, or -1 for no bound",
            "RIALTO-E003 Thing.name: @Pattern(regex = 1) is not a string",
            "RIALTO-E003 Thing.long: @Length(max = 3000000000) is not a count: 0 or more, or -1 for no bound",
            "RIALTO-E003 Thing.suffixed: @Length(max = 5L) is not a count: 0 or more, or -1 for no bound",
            "RIALTO-E003 Thing.letter: @Length(max = 'A') is not a count: 0 or more, or -1 for no bound",
            "RIALTO-E003 Thing.wide: @Decimal(precision = 10L) is not an Int",
            "RIALTO-E003 Thing.price: @Decimal(precision = \"10\") is not an Int",
            "RIALTO-E003 Thing.cost: @Decimal(scale = UNKNOWN) is not a literal or a constant of the sources",
            "RIALTO-E003 Thing.a: @AbsentWhen(members = [1]) is not an array of strings",
            "RIALTO-E003 Thing.b: @AbsentWhen(members = 1) is not an array of strings",
            "RIALTO-E003 Thing.c: @RequiredWhen(members = 1) is not a string",
            "RIALTO-E003 Thing.d: @RequiredWhen(members = \"\") is empty",
            "RIALTO-E003 Thing.e: @RequiredWhen(members = [\"e\"]) is not a string",
            "RIALTO-E001 Thing.any: the type 'List<*>' has no contract type",
            "RIALTO-E001 Thing.keyed: the type 'Map<String?,Int>' has no contract type",
        )
    }

    @Test
    fun `an annotation resolves as Kotlin resolves a name, a declaration of the package before a wildcard import`() {
        // when
        val types =
            buildFiles(
                mapOf(
                    "Own.kt" to "package example\n\nannotation class Length(val max: Int)\n",
                    "Uses.kt" to
                        "package example\n\nimport dev.buijs.rialto.annotations.*\n\n" +
                        "@Value\ndata class Name(@Length(max = 3) val text: String)\n",
                    "Other.kt" to
                        "package other\n\nimport jakarta.persistence.*\n\n@Entity\ndata class Row(val id: Int)\n",
                    "Inside.kt" to "package dev.buijs.rialto.annotations\n\n@Value\ndata class Inside(val a: Int)\n",
                ),
            ).valueOrFail().types

        // then
        assertThat(types.keys).containsExactlyInAnyOrder("Name", "Inside")
        assertThat(types["Name"]).isEqualTo(TypeDecl.Value(properties = mapOf("text" to Property(type = "string"))))
    }

    @Test
    fun `a shape, an array or a typealias as a type has a hint of its own`() {
        // when
        val diagnostics =
            build(
                """
                typealias Code = String

                @Value
                data class Line(val code: String)

                @Shape(Line::class)
                data class LineInput(val code: String)

                @Value
                data class Order(
                    val input: LineInput,
                    val names: Array<String>,
                    val counts: IntArray,
                    val code: Code,
                    val codes: List<Code>,
                )
                """,
            ).diagnostics

        // then
        assertThat(diagnostics.map { "${it.message} | ${it.hint}" }).containsExactly(
            "Order.input: the type 'LineInput' has no contract type | " +
                "LineInput is a shape, which is no type: name its source, or another class annotated as a type",
            "Order.names: the type 'Array<String>' has no contract type | " +
                "An array has no contract type: use a List<String>",
            "Order.counts: the type 'IntArray' has no contract type | An array has no contract type: use a List<Int>",
            "Order.code: the type 'Code' has no contract type | " +
                "Code is a typealias, which the export does not read: write the type it stands for",
            "Order.codes: the type 'List<Code>' has no contract type | " +
                "Code is a typealias, which the export does not read: write the type it stands for",
        )
    }

    @Test
    fun `an enum argument is an entry of its enum of Rialto, as the imports tell it`() {
        // when
        val types = buildFiles(ENUM_ARGUMENTS).valueOrFail().types

        // then
        assertThat(types.mapValues { (_, type) -> phases(type) }).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                "Star" to listOf(DefaultPhase.DECODE, DefaultPhase.BUSINESS),
                "Alias" to listOf(DefaultPhase.BUSINESS, DefaultPhase.DECODE, DefaultPhase.STORAGE),
                "All" to listOf(DefaultPhase.STORAGE),
            ),
        )
    }

    @Test
    fun `an entry of another enum, of a class of the sources or without an import is no enum argument`() {
        // when
        val findings = buildFiles(NO_ENUM_ARGUMENTS).diagnostics.map { "${it.id} ${it.message}" }

        // then
        assertThat(findings).containsExactly(
            "RIALTO-E003 Own.a: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 Other.a: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 Other.b: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 Other.c: @Default needs a value in JSON and a phase: $PHASES",
            "RIALTO-E003 OtherInput.a: @Role needs a role: $ROLES",
        )
    }

    @Test
    fun `every phase and every role of the annotations is one the export reads`() {
        // given
        val phases = Phase.entries.joinToString("\n") { "@Default(value = \"1\", phase = Phase.$it) val p$it: Int," }
        val plain = RoleKind.entries.joinToString("\n") { "val p$it: Int," }
        val roles = RoleKind.entries.joinToString("\n") { "@Role(RoleKind.$it${provider(it)}) val p$it: Int," }
        val source =
            "@Value\ndata class Phases(\n$phases\n)\n\n@Value\ndata class Plain(\n$plain\n)\n\n" +
                "@Shape(Plain::class)\ndata class Roles(\n$roles\n)"

        // when
        val contract = build(source).valueOrFail()

        // then
        assertThat(phases(contract.types.getValue("Phases")).map { it?.name }).isEqualTo(Phase.entries.map { it.name })
        assertThat(
            contract.shapes
                .getValue("Roles")
                .properties.values
                .map { it.role.name },
        ).isEqualTo(RoleKind.entries.map { it.name })
    }

    @Test
    fun `an annotation is a class nested where it is written before it is Rialto's, as kotlinc finds it`() {
        // when
        val types = buildFiles(NESTED_ANNOTATIONS).valueOrFail().types

        // then
        assertThat(types).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                "Kept" to TypeDecl.Value(properties = mapOf("x" to Property(type = "int32"))),
                "Own" to TypeDecl.Value(properties = mapOf("text" to Property(type = "string"))),
            ),
        )
    }

    @Test
    fun `an annotation that another import with a wildcard brings as well is ambiguous`() {
        // when
        val diagnostic = buildFiles(AMBIGUOUS_ANNOTATION).diagnostics.single()

        // then
        assertThat("${diagnostic.id} ${diagnostic.location} ${diagnostic.message}").isEqualTo(
            "RIALTO-E003 Row.kt:7:1 Row: @Value is ambiguous with other.Value, as both are imported with *",
        )
        assertThat(diagnostic.hint).isEqualTo("Import dev.buijs.rialto.annotations.Value by its name")
    }

    @Test
    fun `a type is a class nested in the companion of its class or of one around it, but not of a superclass`() {
        // when
        val types = buildFiles(COMPANIONS).valueOrFail().types

        // then
        assertThat(types.filterValues { it is TypeDecl.Enum }).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                "A" to TypeDecl.Enum(members = listOf("COMPANION")),
                "B" to TypeDecl.Enum(members = listOf("NESTED")),
                "C" to TypeDecl.Enum(members = listOf("COMPANION")),
                "D" to TypeDecl.Enum(members = listOf("PACKAGE")),
            ),
        )
    }

    @Test
    fun `a range has inclusive and exclusive bounds and a multiple, on a property and on a shape`() {
        // when
        val contract =
            build(
                """
                @Entity
                data class Line(
                    @Identity val id: UUID,
                    @Range(exclusiveMin = "0", exclusiveMax = "100", multipleOf = "0.5") val weight: BigDecimal,
                    @Range("1", "10", "0", "11", "1") val count: Int,
                )

                @Shape(Line::class)
                data class LineInput(@Range(exclusiveMin = "1", multipleOf = "1") val weight: BigDecimal)
                """,
            ).valueOrFail()

        // then
        assertThat(contract.types["Line"]?.declared).containsExactlyEntriesOf(
            mapOf(
                "id" to Property(type = "uuid"),
                "weight" to
                    Property(
                        type = "decimal",
                        exclusiveMinimum = BigDecimal("0"),
                        exclusiveMaximum = BigDecimal("100"),
                        multipleOf = BigDecimal("0.5"),
                    ),
                "count" to
                    Property(
                        type = "int32",
                        minimum = BigDecimal("1"),
                        maximum = BigDecimal("10"),
                        exclusiveMinimum = BigDecimal("0"),
                        exclusiveMaximum = BigDecimal("11"),
                        multipleOf = BigDecimal("1"),
                    ),
            ),
        )
        assertThat(contract.shapes["LineInput"]?.properties).containsExactlyEntriesOf(
            mapOf(
                "weight" to
                    ShapeProperty(
                        role = Role.CALLER,
                        exclusiveMinimum = BigDecimal("1"),
                        multipleOf = BigDecimal("1"),
                    ),
            ),
        )
        assertThat(findings("@Value\ndata class Odd(@Range(multipleOf = \"half\") val weight: BigDecimal)"))
            .containsExactly("RIALTO-E003 Odd.weight: @Range(multipleOf = \"half\") is not a number")
    }

    @Test
    fun `a value class wraps decimal(p,s) with @Decimal on its parameter`() {
        // when
        val types =
            types(
                """
                @Value
                value class Amount(@Decimal(precision = 10, scale = 2) val value: BigDecimal)

                @Value
                value class Ratio(val value: BigDecimal)
                """,
            )

        // then
        assertThat(types["Amount"]).isEqualTo(TypeDecl.Value(wraps = "decimal(10,2)"))
        assertThat(types["Ratio"]).isEqualTo(TypeDecl.Value(wraps = "decimal"))
        assertThat(findings("@Value\nvalue class Odd(@Decimal(precision = 10) val value: BigDecimal)"))
            .containsExactly("RIALTO-E003 Odd.value: @Decimal needs the argument scale")
    }

    @Test
    fun `a data class with @Value(wraps = true) wraps its one scalar property, and anything else is reported`() {
        // expect
        assertThat(types("@Value(wraps = true)\ndata class Email(val value: String)")["Email"])
            .isEqualTo(TypeDecl.Value(wraps = "string"))
        assertThat(
            findings(
                """
                @Value(wraps = true)
                data class Two(val a: String, val b: String)

                @Value(wraps = true)
                class Codes(vararg val codes: String)

                @Value(invariant = "check", wraps = true)
                class NoConstructor
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 @Value(wraps = true) on Two needs exactly one property, of a scalar",
            "RIALTO-E003 @Value(wraps = true) on Codes needs exactly one property, of a scalar",
            "RIALTO-E003 @Value on NoConstructor needs a primary constructor: its parameters are the properties",
        )
    }

    @Test
    fun `a wrapper of a value that may be null is reported, as the contract has no such wrapper`() {
        // when
        val diagnostics = build(NULLABLE_WRAPPERS).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.message}" }).containsExactly(
            "RIALTO-E001 MaybeEmail.value: a wrapper wraps a value, which cannot be null",
            "RIALTO-E001 MaybeCount.value: a wrapper wraps a value, which cannot be null",
        )
        assertThat(diagnostics.first().hint)
            .isEqualTo("A property of the type MaybeEmail that may be absent has a nullable type, such as String?")
    }

    @Test
    fun `a union of a type that is not sealed is reported, as only a sealed type knows its variants`() {
        // expect
        assertThat(findings(OPEN_UNIONS)).containsExactly(
            "RIALTO-E003 @Union on Open needs a sealed interface or a sealed class",
            "RIALTO-E003 @Union on Abstract needs a sealed interface or a sealed class",
        )
    }

    @Test
    fun `a variant without a primary constructor is reported, and an object variant has no properties`() {
        // expect
        assertThat(
            findings(
                """
                @Union("kind")
                sealed interface Animal

                class Cat : Animal

                data object Fish : Animal

                data class Dog(val name: String) : Animal
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Cat, a variant of Animal, needs a primary constructor: its parameters are the properties",
        )
        assertThat(types("@Union(\"kind\")\nsealed interface A\n\ndata object B : A\n\ndata object C : A")["B"])
            .isEqualTo(TypeDecl.Value(properties = emptyMap()))
    }

    @Test
    fun `an Optional has no contract type, with a hint for a nullable type`() {
        // expect
        assertThat(build("@Value\ndata class Odd(val box: java.util.Optional<String>)").diagnostics.single().hint)
            .isEqualTo("A value that may be absent has a nullable type, such as String?")
    }

    @Test
    fun `a finding about a property is at the line of its name, and one about a class at the line of the class`() {
        // when
        val diagnostics = build(LINES).diagnostics

        // then
        assertThat(diagnostics.map { "${it.location?.line} ${it.message}" }).containsExactlyInAnyOrder(
            "17 Order.a: @Length(max = \"x\") is not a count: 0 or more, or -1 for no bound",
            "18 Order.b: @Length has no argument maximum",
            "19 Order.c: @Pattern is written twice, but it is not repeatable",
            "20 Order.d: @Decimal is for a BigDecimal, not for 'String'",
            "21 Order.e: the type 'java.util.Optional<String>' has no contract type",
            "23 Order.f: @Length(max = -2) is not a count: 0 or more, or -1 for no bound",
            "28 Price.amount: @Identity does not go on a property of a value",
            "32 @Entity on NoId needs a property with @Identity, as an entity has an identity",
            "36 NewOrder.a: its type is int32, where Order.a is string",
        )
    }

    @Test
    fun `a vararg, a parameter that declares no property, and an inner class of a generic class are reported`() {
        // when
        val outcome =
            build(
                """
                @Value
                class Odd(
                    vararg val codes: String,
                    note: String,
                    val item: Holder<String>.Item,
                )

                class Holder<T> {
                    inner class Item
                }
                """,
            )

        // then
        assertThat(outcome.diagnostics.map { "${it.id} ${it.location?.line} ${it.message} (${it.hint})" })
            .containsExactly(
                "RIALTO-E003 17 Odd.note: a parameter without val or var declares no property " +
                    "(Declare it with val, or take it out of the constructor)",
                "RIALTO-E001 16 Odd.codes: a vararg is an array of String, which has no contract type (Use a List<String>)",
                "RIALTO-E001 18 Odd.item: the type 'Holder<String>.Item' has no contract type " +
                    "(Declare Item as a class that is not inner, or on its own)",
            )
    }

    @Test
    fun `a property is described by its tag in the documentation of its class, or else by its own documentation`() {
        // when
        val coded =
            types(
                """
                /**
                 * A code.
                 *
                 * @property code The code of the tag.
                 */
                @Value
                data class Coded(
                    /** Its own, which the tag of the class goes before. */
                    val code: String,
                    /** The note. */
                    val note: String,
                    /** @see Other */
                    val other: String,
                    val bare: String,
                )
                """,
            )["Coded"] as TypeDecl.Value

        // then
        assertThat(coded.properties.mapValues { it.value.description })
            .containsExactlyEntriesOf(
                mapOf("code" to "The code of the tag.", "note" to "The note.", "other" to null, "bare" to null),
            )
    }

    @Test
    fun `a type is the class its name stands for where it is written, as the compiler finds it`() {
        // given
        val base =
            Contract(
                rialto = "1.0.0",
                info = Info("base", "1.0.0"),
                types = mapOf("Money" to TypeDecl.Value(properties = mapOf("amount" to Property(type = "int32")))),
            )

        // when
        val types = buildFiles(NAMESAKES, base).valueOrFail().types

        // then
        assertThat(types.keys).containsExactlyInAnyOrder("Money", "Payment", "Cash", "Iban", "Status", "Size", "Parcel")
        assertThat((types["Payment"] as TypeDecl.Union).variants)
            .containsExactlyEntriesOf(mapOf("cash" to "Cash", "iban" to "Iban"))
        assertThat(types["Status"]).isEqualTo(TypeDecl.Enum(members = listOf("OPEN")))
        assertThat((types["Parcel"] as TypeDecl.Value).properties.mapValues { it.value.type })
            .containsExactlyEntriesOf(
                mapOf(
                    "status" to "Status",
                    "notes" to "map<string, string?>",
                    "payment" to "Payment",
                    "length" to "duration",
                    "price" to "Money",
                    "size" to "Size",
                ),
            )
    }

    @Test
    fun `an import by name goes before a class of the package without a name, also in that package`() {
        // when
        val types = buildFiles(UNNAMED_PACKAGE).valueOrFail().types

        // then
        assertThat(types.keys).containsExactlyInAnyOrder("Duration", "Inner", "Parcel", "Order")
        assertThat((types["Parcel"] as TypeDecl.Value).properties.mapValues { it.value.type })
            .containsExactlyEntriesOf(mapOf("pause" to "duration", "inner" to "Inner"))
        assertThat((types["Order"] as TypeDecl.Value).properties.mapValues { it.value.type })
            .containsExactlyEntriesOf(mapOf("pause" to "duration", "inner" to "Inner"))
    }

    @Test
    fun `a class of the package without a name is found from another package through an import only`() {
        // when
        val findings = buildFiles(UNNAMED_PACKAGE_UNSEEN).diagnostics.map { "${it.id} ${it.message}" }

        // then
        assertThat(findings).containsExactly(
            "RIALTO-E001 Order.marker: the type 'Marker' has no contract type",
            "RIALTO-E001 Order.inner: the type 'Outer.Inner' has no contract type",
        )
    }

    @Test
    fun `a class of the sources that exports no type is no type, also when another class of its name is one`() {
        // when
        val diagnostics = buildFiles(UNEXPORTED).diagnostics

        // then
        assertThat(diagnostics.map { "${it.id} ${it.location} ${it.message} (${it.hint})" }).containsExactly(
            "RIALTO-E001 Shop.kt:11:1 Order.address: the type 'Address' has no contract type " +
                "(Annotate Address for export, such as with @Value)",
            "RIALTO-E001 Shop.kt:11:1 Order.addresses: the type 'List<Address>' has no contract type " +
                "(Annotate Address for export, such as with @Value)",
            "RIALTO-E001 Shop.kt:11:1 Order.length: the type 'Duration' has no contract type " +
                "(Annotate Duration for export, such as with @Value)",
            "RIALTO-E001 Shop.kt:11:1 Order.elapsed: the type 'Elapsed' has no contract type " +
                "(Use a supported scalar, a collection of them, an enum, or a class annotated for export)",
            "RIALTO-E001 Shop.kt:23:1 Crate.box: the type 'Box<String>' has no contract type " +
                "(Use a supported scalar, a collection of them, an enum, or a class annotated for export)",
            "RIALTO-E004 Shop.kt:14:1 @Shape on NewAddress: 'shop.Address' is not an exported type " +
                "or a type of the base (null)",
            "RIALTO-E004 Shop.kt:17:1 @Shape on NewDuration: 'shop.Duration' is not an exported type " +
                "or a type of the base (null)",
        )
    }

    @Test
    fun `a property is owned or referred to, not both`() {
        // expect
        assertThat(
            findings(
                """
                @Entity
                data class Part(@Identity val id: UUID)

                @Entity
                data class Machine(@Identity val id: UUID, @Owned @Reference val part: Part)
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Machine.part: @Owned and @Reference exclude each other: a property is owned or referred to, " +
                "not both",
        )
    }

    @Test
    fun `a shape may be a shape of a type of the base`() {
        // given
        val base =
            Contract(
                rialto = "1.0.0",
                info = Info("base", "1.0.0"),
                types =
                    mapOf(
                        "Note" to
                            TypeDecl.Entity(
                                identity = listOf("id"),
                                properties =
                                    mapOf(
                                        "id" to Property(type = "uuid"),
                                        "text" to Property(type = "string"),
                                    ),
                            ),
                    ),
            )

        // when
        val outcome = build("@Shape(Note::class)\ndata class NoteView(val text: String)", base = base)

        // then
        assertThat(outcome.valueOrFail().shapes["NoteView"]).isEqualTo(
            Shape(source = "Note", properties = mapOf("text" to ShapeProperty(role = Role.CALLER))),
        )
    }

    /** The provider that only the role `APPLICATION` takes, as an argument after it. */
    private fun provider(role: RoleKind): String = if (role == RoleKind.APPLICATION) ", provider = \"p\"" else ""

    private companion object {
        val WRONG_KINDS =
            """
            @Projection(Thing::class)
            data class Summary(@From(UNKNOWN) val id: UUID)

            @Enum(extensible = 1)
            enum class Mood { calm }

            @Entity(aggregateRoot = "yes", invariant = "")
            data class Thing(
                @Identity val id: UUID,
                @Pattern(regex = 1) @Length(max = "80") val name: String,
                @Length(max = 3000000000) val long: String,
                @Length(max = 5L) val suffixed: String,
                @Length(max = 'A') val letter: String,
                @Decimal(precision = 10L, scale = 2) val wide: BigDecimal,
                @Decimal(precision = "10", scale = 2) val price: BigDecimal,
                @Decimal(precision = 10, scale = UNKNOWN) val cost: BigDecimal,
                @AbsentWhen(property = "name", members = [1]) val a: String?,
                @AbsentWhen(property = "name", members = 1) val b: String?,
                @RequiredWhen("name", 1) val c: String?,
                @RequiredWhen("name", "") val d: String?,
                @RequiredWhen("name", "x", ["e"]) val e: String?,
                val any: List<*>,
                val keyed: Map<String?, Int>,
            )
            """

        /** Arguments that Kotlin refuses: by a name or at a position the annotation lacks, twice, or missing. */
        val SIGNATURES =
            """
            @Entity(aggregate = true)
            data class Order(@Identity("x") val id: UUID)

            @Value
            data class Checked(
                @Length(maximum = 80) val a: String,
                @Pattern("x", "y") val b: String,
                @Length(1, min = 2) val c: String,
                @Length(min = 1) @Length(max = 2) val d: String,
                @Pattern val e: String,
                @RequiredWhen("kind", "a", members = ["b"]) val g: String?,
                @RequiredWhen("kind", "a", "b") val h: String?,
            )
            """

        /** An empty string for each argument without a default, and for a member. */
        val EMPTY =
            """
            @Value
            data class Empty(
                @Pattern("") val a: String,
                @Format(name = "") val b: String,
                @MinimumOf("") val c: Int,
                @MaximumOf(property = "") val d: Int,
                @RequiredWhen("", "x") val e: String?,
                @AbsentWhen(property = "kind", members = ["x", ""]) val f: String?,
            )

            @Projection(Empty::class)
            data class Summary(@From("") val a: String)

            @Union("")
            sealed interface Nameless

            data class One(val n: String) : Nameless

            data class Two(val n: String) : Nameless

            @Union("kind")
            sealed interface Pay

            @Variant("")
            data class Card(val n: String) : Pay

            data class Cash(val n: String) : Pay
            """

        /** Annotations of Kotlin, which the wildcard import of the Rialto annotations does not shadow. */
        val FOREIGN =
            """
            @Deprecated("old")
            @Suppress("unused")
            data class Legacy(@Suppress("x") val a: String)

            @JvmInline
            @Value
            value class Id(val v: String)
            """

        /** A source as a string and as a number, where a class literal belongs. */
        val CLASS_LITERALS =
            """
            @Entity
            data class Thing(@Identity val id: UUID)

            @Projection(source = "Thing")
            data class Summary(val id: UUID)

            @Shape(1)
            data class Input(val id: UUID)
            """

        /** Wrappers of a scalar that may be null, by a value class and by `@Value(wraps = true)`. */
        val NULLABLE_WRAPPERS =
            """
            @Value
            value class MaybeEmail(val value: String?)

            @Value(wraps = true)
            data class MaybeCount(val value: Int?)
            """

        /** Unions of an interface and an abstract class, neither sealed. */
        val OPEN_UNIONS =
            """
            @Union("kind")
            interface Open

            data class A(val a: String) : Open

            data class B(val b: String) : Open

            @Union("kind")
            abstract class Abstract

            data class C(val c: String) : Abstract()

            data class D(val d: String) : Abstract()
            """

        /** A shape that the base declares as well. */
        val SHAPE_IN_BASE =
            """
            @Entity
            data class Thing(@Identity val id: UUID)

            @Shape(Thing::class)
            data class NewThing(val id: UUID)
            """

        /** Classes of the same names in two packages: a type, a shape, and an enum that a property refers to twice. */

        /** Classes of one name in two packages, which the compiler tells apart by the imports; verified with kotlinc. */
        val NAMESAKES =
            mapOf(
                "Billing.kt" to
                    """
                    package billing

                    import dev.buijs.rialto.annotations.*

                    @Union("kind")
                    sealed interface Payment

                    @Value
                    data class Cash(val amount: Int) : Payment

                    @Value
                    data class Iban(val number: String) : Payment

                    enum class Status { OPEN }
                    """.trimIndent(),
                "Shipping.kt" to
                    """
                    package shipping

                    import billing.Payment as BillingPayment
                    import billing.Status
                    import com.acme.Money
                    import dev.buijs.rialto.annotations.*
                    import java.time.*

                    interface Payment

                    data class Card(val number: String) : Payment

                    enum class Status { SENT }

                    @Value
                    data class Parcel(
                        val status: Status,
                        val notes: Map<String, String?>,
                        val payment: BillingPayment,
                        val length: Duration,
                        val price: Money,
                        val size: Size,
                    ) {
                        enum class Size { SMALL }
                    }
                    """.trimIndent(),
            )

        /** Classes of the sources without an annotation, one of them named as another that is exported. */
        val UNEXPORTED =
            mapOf(
                "Billing.kt" to
                    """
                    package billing

                    import dev.buijs.rialto.annotations.*

                    @Value
                    data class Address(val street: String, val iban: String)
                    """.trimIndent(),
                "Shop.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*
                    import kotlin.time.Duration as Elapsed

                    class Address(val city: String)

                    class Duration(val days: Int, val hours: Int)

                    @Value
                    data class Order(val address: Address, val addresses: List<Address>, val length: Duration, val elapsed: Elapsed)

                    @Shape(Address::class)
                    data class NewAddress(val city: String)

                    @Shape(Duration::class)
                    data class NewDuration(val days: Int)

                    @Value
                    data class Box<T>(val label: String)

                    @Value
                    data class Crate(val box: Box<String>)
                    """.trimIndent(),
            )

        val TWO_PACKAGES =
            mapOf(
                "Billing.kt" to
                    """
                    package billing

                    import dev.buijs.rialto.annotations.*

                    @Value
                    data class Address(val street: String)

                    @Shape(Address::class)
                    data class NewAddress(val street: String)

                    enum class Status { open }

                    @Value
                    data class Order(val status: Status, val again: Status)
                    """.trimIndent(),
                "Shipping.kt" to
                    """
                    package shipping

                    import dev.buijs.rialto.annotations.*

                    @Value
                    data class Address(val city: String)

                    @Shape(Address::class)
                    data class NewAddress(val city: String)

                    enum class Status { sent }

                    @Value
                    data class Parcel(val status: Status, val again: Status)
                    """.trimIndent(),
            )

        /** Two annotations of a type on one class, and two variants with one discriminator value. */
        val ONE_OF_EACH =
            """
            @Entity
            @Value
            data class Both(@Identity val id: UUID)

            @Union("method")
            sealed interface Payment

            data class Card(val number: String) : Payment

            @Variant("card")
            data class CreditCard(val number: String) : Payment
            """

        /** Members by position, an array of them spread with `*`, also after a single member. */
        val SPREAD =
            """
            @Value
            data class Rule(
                @RequiredWhen("status", *arrayOf("shipped", "delivered")) val tracking: String?,
                @AbsentWhen("status", "open", *["draft"]) val closedAt: String?,
            )
            """

        /** A JPA entity: its explicit import wins over the wildcard import of the Rialto annotations. */
        val JPA =
            """
            package example

            import dev.buijs.rialto.annotations.*
            import jakarta.persistence.Entity

            @Entity
            class JpaThing(val id: Long)
            """.trimIndent()

        /** An annotation named like one of Rialto, without an import. */
        val BARE =
            """
            package example

            @Value
            class Bare(val id: Long)
            """.trimIndent()

        /** Rialto annotations imported by name and by alias. */
        val ALIASED =
            """
            package example

            import dev.buijs.rialto.annotations.Length
            import dev.buijs.rialto.annotations.Value as RialtoValue

            @RialtoValue
            data class Money(@Length(max = 3) val currency: String)
            """.trimIndent()

        /** An annotation of Rialto on each place that does not take it; verified with Kotlin 2.4.21. */
        val PLACES =
            """
            @Entity
            data class Order(@Identity val id: UUID, @From("a.b") val total: Int)

            @Value
            data class Line(
                @Identity val id: UUID,
                @Role(RoleKind.CALLER) val quantity: Int,
                @Decimal(precision = 10, scale = 2) val code: String,
                @Decimal(precision = 10, scale = 2) val amounts: List<BigDecimal>,
                @Decimal(precision = 10, scale = 2) val price: BigDecimal?,
            )

            @Value
            @JvmInline
            value class Email(@Length(max = 80) val value: String)

            @Projection(source = Order::class)
            data class OrderView(@Length(max = 3) val id: UUID)

            @Shape(source = Order::class)
            data class OrderInput(@Default("1", Phase.DECODE) val total: Int)

            data class Plain(@Length(max = 3) val a: String, @Decimal(precision = 1, scale = 0) val b: String)

            enum class Size(@Length(max = 3) val code: String) { S("s") }

            @Entity
            enum class Mood { HAPPY }

            @Union("kind")
            sealed interface Pay

            @Union("method")
            sealed interface Card : Pay

            data class Cash(val amount: Int) : Pay

            @Enum
            sealed interface Tier {
                @Variant("gold")
                data object Gold : Tier
            }

            @Entity
            @Shape(source = Order::class)
            data class Both(@Identity val id: UUID)
            """

        /** A variant of two unions, and an enum class as a variant; verified with Kotlin 2.4.21. */
        val TWO_UNIONS =
            """
            @Union("kind")
            sealed interface A

            @Union("kind")
            sealed interface B

            data class X(@Identity val id: UUID, val plain: Int) : A, B

            data class Y(val a: Int) : A

            data class Z(val b: Int) : B

            enum class Coin : A { PENNY }
            """

        /** Collections in collections, and keys of maps that K2.12 refuses; verified with Kotlin 2.4.21. */
        val NESTED =
            """
            @Value
            data class Money(val amount: BigDecimal)

            @Value
            @JvmInline
            value class Code(val value: String)

            @Value
            data class Nested(
                val grid: List<List<String>>,
                val index: Map<String, Map<String, Int>>,
                val rows: Set<Map<UUID, Int>>,
                val byFlag: Map<Boolean, Int>,
                val byMoney: Map<Money, Int>,
                val byCode: Map<Code, Int>,
                val byMaybe: Map<String?, Int>,
            )
            """

        /** The keys of maps that K2.12 takes, and a list of JSON objects; verified with Kotlin 2.4.21. */
        val KEYS =
            """
            enum class Status { OPEN }

            @Enum
            sealed interface Tier {
                data object Gold : Tier
            }

            @Value
            data class Keys(
                val byStatus: Map<Status, Int>,
                val byTier: Map<Tier, Int>,
                val byDay: Map<LocalDate, Long>,
                val documents: List<Map<String, Any?>>,
            )
            """

        /** An enum and a value of a base, as keys of a map. */
        val BASE_KEYS =
            mapOf(
                "Level" to TypeDecl.Enum(members = listOf("low")),
                "Price" to TypeDecl.Value(properties = mapOf("amount" to Property(type = "decimal"))),
            )

        /** An entity without identity, sources and wrappers that export nothing, abstract variants; Kotlin 2.4.21. */
        val RULES =
            """
            @Entity
            data class Anonymous(val name: String)

            data class Plain(val id: UUID)

            @Projection(source = Plain::class)
            data class PlainView(val id: UUID)

            @Value
            data class Address(val city: String)

            @Value
            @JvmInline
            value class Home(val address: Address)

            @Value
            @JvmInline
            value class Tags(val values: List<String>)

            @Union("kind")
            sealed interface Payment

            sealed class Voucher(val code: String) : Payment

            data class Gift(val note: String) : Voucher("g")

            abstract class Coupon(val code: String) : Payment

            data class Cash(val amount: Int) : Payment

            @Value
            abstract class Base(val a: Int)

            @Value
            data class Amounts(
                @Decimal(-5, 2) val a: BigDecimal,
                @Decimal(39, 0) val b: BigDecimal,
                @Decimal(2, 3) val c: BigDecimal,
                @Decimal(5, -1) val d: BigDecimal,
            )
            """

        /** Shapes and projections whose classes differ from their source; verified with Kotlin 2.4.21. */
        val DERIVED =
            """
            @Entity
            data class Order(
                @Identity val id: UUID,
                val code: String,
                val note: String?,
                @Decimal(precision = 10, scale = 2) val total: BigDecimal,
                val destination: Place?,
                val lines: List<String>,
            )

            @Value
            data class Place(val city: String, val street: String?)

            @Shape(source = Order::class)
            data class NewOrder(
                val code: Int,
                val note: String,
                val total: BigDecimal,
                val lines: List<String>?,
                val bogus: String,
            )

            @Shape(source = Order::class, partial = true)
            data class PatchOrder(val code: String?, val lines: List<String>?, val note: java.util.Optional<String>)

            @Projection(source = Order::class)
            data class OrderView(
                val id: UUID,
                @From("destination.city") val city: String,
                @From("destination.street") val street: String?,
                @From("destination.town") val town: String?,
                val code: String?,
                val total: Long,
            )

            @Shape(source = Order::class)
            data class Roles(
                @Role(RoleKind.APPLICATION) val id: UUID,
                @Role(RoleKind.CALLER, provider = "p") val code: String,
            )
            """

        const val NESTED_HINT =
            "A collection holds no collection (K2.12): hold the inner one in a class of its own, such as with @Value"
        const val KEY_HINT =
            "A map key is never null, and is a string, uuid, int32, int64 or date of the contract, or an enum (K2.12)"
        const val DECIMAL = "its precision is 1 to 38, and its scale 0 to the precision"

        /** Two projections of one name, the second of other types; verified with Kotlin 2.4.21. */
        val TWO_VIEWS =
            mapOf(
                "Billing.kt" to
                    "package billing\n\nimport dev.buijs.rialto.annotations.*\nimport java.util.UUID\n\n" +
                    "@Entity\ndata class Order(@Identity val id: UUID)\n\n" +
                    "@Projection(source = Order::class)\ndata class OrderView(val id: UUID)\n",
                "Shipping.kt" to
                    "package shipping\n\nimport billing.Order\nimport dev.buijs.rialto.annotations.*\n\n" +
                    "@Projection(source = Order::class)\ndata class OrderView(val id: Int, val other: String)\n",
            )

        /** Findings about properties on lines of their own, below their classes, from line 14 on. */
        val LINES =
            """
            @Entity
            data class Order(
                @Identity val id: UUID,
                @Length(max = "x") val a: String,
                @Length(maximum = 1) val b: String,
                @Pattern("x") @Pattern("y") val c: String,
                @Decimal(precision = 5, scale = 2) val d: String,
                val e: java.util.Optional<String>,
                @Length(max = -2)
                val f: String,
            )

            @Value
            data class Price(
                @Identity val amount: Int,
            )

            @Entity
            data class NoId(val x: Int)

            @Shape(source = Order::class)
            data class NewOrder(
                val a: Int,
            )
            """

        /**
         * Two projections in a circle, one that leads into it, and a projection and a shape of a union of values;
         * verified with Kotlin 2.4.21.
         */
        val CIRCLE =
            """
            @Projection(source = Cycle2::class)
            data class Cycle1(val x: Int)

            @Projection(source = Cycle1::class)
            data class Cycle2(val x: Int)

            @Projection(source = Cycle1::class)
            data class Into(val x: Int)

            @Shape(source = Cycle1::class)
            data class NewCycle(val x: Int)
            """

        /** A union of values and an enum: neither has a property for a projection or a shape to take. */
        val NO_PROPERTIES =
            """
            @Union("kind")
            sealed interface Pay

            data class Card(val n: String) : Pay

            data class Cash(val a: Int) : Pay

            @Projection(source = Pay::class)
            data class PayView(val n: String)

            @Shape(source = Pay::class)
            data class NewPay(val n: String)

            @Enum
            enum class Level { LOW, HIGH }

            @Projection(source = Level::class)
            data class LevelView(val n: String)

            @Shape(source = Level::class)
            data class NewLevel(val n: String)
            """

        /** What a property of a value takes, as a hint names it. */
        const val PROPERTY =
            "@Owned, @Reference, @Length, @Range, @Items, @Pattern, @Format, @Decimal, @Default, @RequiredWhen, " +
                "@AbsentWhen, @MinimumOf and @MaximumOf"

        /** A union, and a variant of it that is a union itself. */
        const val PAY = "@Union(\"kind\")\nsealed interface Pay\n\ndata class Cash(val amount: Int) : Pay"
        const val CARD = "@Union(\"method\")\nsealed interface Card : Pay"

        /**
         * A class `Duration` and a class `Outer` of the package without a name: an import by name goes before the
         * first, also in that package itself, and brings the second to another package; verified with kotlinc 2.4.21.
         */
        val UNNAMED_PACKAGE =
            mapOf(
                "Root.kt" to
                    """
                    import dev.buijs.rialto.annotations.*

                    @Value
                    data class Duration(val seconds: Long)

                    class Outer {
                        @Value
                        data class Inner(val x: String)
                    }
                    """.trimIndent(),
                "Parcel.kt" to
                    """
                    import dev.buijs.rialto.annotations.*
                    import java.time.Duration

                    @Value
                    data class Parcel(
                        val pause: Duration,
                        val inner: Outer.Inner,
                    )
                    """.trimIndent(),
                "shop/Order.kt" to
                    """
                    package shop

                    import Outer
                    import dev.buijs.rialto.annotations.*
                    import java.time.Duration

                    @Value
                    data class Order(
                        val pause: Duration,
                        val inner: Outer.Inner,
                    )
                    """.trimIndent(),
            )

        /**
         * Classes of the package without a name, named in another package without an import: kotlinc 2.4.21 does not
         * resolve `Marker`; it does resolve `Outer.Inner`, unless it imports an `Outer` by default, which the export
         * cannot tell, so it reads neither.
         */
        val UNNAMED_PACKAGE_UNSEEN =
            mapOf(
                "Root.kt" to
                    """
                    import dev.buijs.rialto.annotations.*

                    @Value
                    data class Marker(val x: String)

                    class Outer {
                        @Value
                        data class Inner(val x: String)
                    }
                    """.trimIndent(),
                "shop/Order.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*

                    @Value
                    data class Order(
                        val marker: Marker,
                        val inner: Outer.Inner,
                    )
                    """.trimIndent(),
            )

        /**
         * Annotations `Value` and `Length` nested in the sources, which go before those of Rialto where a class is in
         * the body that nests or inherits them, or whose companion nests them, also before an import by name; an
         * annotation on a class is outside its own body, and Kotlin inherits no nested class from an interface, so
         * `Own` and `Kept` are values. Verified with kotlinc 2.4.21.
         */
        val NESTED_ANNOTATIONS =
            mapOf(
                "shop/Nested.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*

                    class Persistence {
                        annotation class Value

                        @Value
                        data class Row(val x: Int)
                    }

                    open class Base {
                        annotation class Value
                    }

                    class Inherits : Base() {
                        @Value
                        data class Inherited(val x: Int)
                    }

                    interface Marks {
                        annotation class Value
                    }

                    class Implements : Marks {
                        @Value
                        data class Kept(val x: Int)
                    }

                    class Holder {
                        companion object {
                            annotation class Value
                        }

                        @Value
                        data class InCompanion(val x: Int)
                    }

                    @Value
                    data class Own(
                        @Length(max = 3) val text: String,
                    ) {
                        annotation class Value

                        annotation class Length(val max: Int)
                    }
                    """.trimIndent(),
                "shop/Named.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.Value

                    class Named {
                        annotation class Value

                        @Value
                        data class Hidden(val x: Int)
                    }
                    """.trimIndent(),
            )

        /** `Value` of `other.*` beside that of Rialto, which kotlinc 2.4.21 refuses as ambiguous. */
        val AMBIGUOUS_ANNOTATION =
            mapOf(
                "other/Value.kt" to "package other\n\nannotation class Value\n",
                "shop/Row.kt" to
                    "package shop\n\nimport dev.buijs.rialto.annotations.*\nimport other.*\n\n" +
                    "@Value\ndata class Row(val x: Int)\n",
            )

        /**
         * Enum classes of one name in the package and in a companion: Kotlin finds the one of the companion of the
         * class a name is written in, named or not, or of a class around it, after one nested in the class itself,
         * and not the one of the companion of a superclass. Verified with kotlinc 2.4.21.
         */
        val COMPANIONS =
            mapOf(
                "shop/Companions.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*

                    enum class A { PACKAGE }

                    enum class B { PACKAGE }

                    enum class C { PACKAGE }

                    enum class D { PACKAGE }

                    @Value
                    data class Own(val a: A) {
                        companion object {
                            enum class A { COMPANION }
                        }
                    }

                    @Value
                    data class Both(val b: B) {
                        enum class B { NESTED }

                        companion object {
                            enum class B { COMPANION }
                        }
                    }

                    class Outer {
                        @Value
                        data class Inner(val c: C)

                        companion object Named {
                            enum class C { COMPANION }
                        }
                    }

                    open class Base {
                        companion object {
                            enum class D { COMPANION }
                        }
                    }

                    @Value
                    class Extends(val d: D) : Base()
                    """.trimIndent(),
            )

        /** Each argument without a default, left out once. */
        val MISSING_ARGUMENTS =
            """
            @Value
            data class Odd(
                @Decimal(precision = 10) val amount: BigDecimal,
                @Decimal(scale = 2) val price: BigDecimal,
                @Default("1") val noPhase: Int,
                @Default(phase = Phase.DECODE) val noValue: Int,
                @AbsentWhen(members = ["a"]) val other: String?,
            )

            @Entity
            data class Thing(@Identity val id: UUID, val other: String)

            @Shape(Thing::class)
            data class ThingInput(
                @Role(provider = "p") val other: String,
            )

            @Union
            sealed interface Nothing

            @Projection
            data class Summary(val id: UUID)

            @Shape(partial = true)
            data class Loose(val id: UUID)
            """

        /** The entries of `Phase` and of `RoleKind`, as a finding names them. */
        const val PHASES = "Phase.DECODE, Phase.BUSINESS or Phase.STORAGE"
        const val ROLES = "RoleKind.CALLER, RoleKind.APPLICATION, RoleKind.STORAGE or RoleKind.DERIVED"

        /**
         * A phase by the name of its enum, imported with `*` or with an alias, or written with its package, and by
         * its own name, imported by name, with an alias or with `*`; kotlinc 2.4.21 compiles each.
         */
        val ENUM_ARGUMENTS =
            mapOf(
                "shop/Star.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*

                    @Value
                    data class Star(
                        @Default(value = "1", phase = Phase.DECODE) val a: Int,
                        @Default(value = "2", phase = dev.buijs.rialto.annotations.Phase.BUSINESS) val b: Int,
                    )
                    """.trimIndent(),
                "shop/Alias.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.Default
                    import dev.buijs.rialto.annotations.Phase as P
                    import dev.buijs.rialto.annotations.Phase.DECODE
                    import dev.buijs.rialto.annotations.Phase.STORAGE as LAST
                    import dev.buijs.rialto.annotations.Value

                    @Value
                    data class Alias(
                        @Default(value = "1", phase = P.BUSINESS) val a: Int,
                        @Default(value = "2", phase = DECODE) val b: Int,
                        @Default(value = "3", phase = LAST) val c: Int,
                    )
                    """.trimIndent(),
                "shop/All.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*
                    import dev.buijs.rialto.annotations.Phase.*

                    @Value
                    data class All(
                        @Default(value = "1", phase = STORAGE) val a: Int,
                    )
                    """.trimIndent(),
            )

        /**
         * No phase: one of a class `Phase` of the sources, which goes before that of Rialto, one of `RoleKind`, one
         * without an import that brings it, and one that an import brings from elsewhere; and no role: one of `Phase`.
         * None compiles.
         */
        val NO_ENUM_ARGUMENTS =
            mapOf(
                "own/Own.kt" to
                    """
                    package own

                    import dev.buijs.rialto.annotations.*

                    enum class Phase { DECODE }

                    @Value
                    data class Own(
                        @Default(value = "1", phase = Phase.DECODE) val a: Int,
                    )
                    """.trimIndent(),
                "shop/Other.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*
                    import own.Phase.DECODE

                    @Value
                    data class Other(
                        @Default(value = "1", phase = RoleKind.STORAGE) val a: Int,
                        @Default(value = "2", phase = BUSINESS) val b: Int,
                        @Default(value = "3", phase = DECODE) val c: Int,
                    )

                    @Shape(Other::class)
                    data class OtherInput(
                        @Role(Phase.STORAGE) val a: Int,
                    )
                    """.trimIndent(),
            )

        /** A class `other.String` that `import other.*` brings, after `kotlin.String`; verified with Kotlin 2.4.21. */
        val BUILT_IN =
            mapOf(
                "String.kt" to "package other\n\nclass String\n",
                "Name.kt" to
                    "package example\n\nimport dev.buijs.rialto.annotations.*\nimport other.*\n\n" +
                    "@Value\ndata class Name(val text: String)\n",
            )
    }
}
