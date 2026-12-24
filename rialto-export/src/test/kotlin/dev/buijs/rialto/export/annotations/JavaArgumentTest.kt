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

package dev.buijs.rialto.export.annotations

import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.PropertyDefaultPhase
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.export.ExportTestBase
import dev.buijs.rialto.export.valueOrFail
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Tests that the arguments of an annotation in Java are read as javac takes them. */
class JavaArgumentTest : ExportTestBase() {
    @Test
    fun `an argument may be a constant of a class or an interface, also by a static import, and members one string`() {
        // when
        val properties =
            (
                javaTypes(
                    """
                    import static example.More.MAX;

                    interface Limits {
                        int CODE = 3;
                        String PREFIX = "x-";
                    }

                    final class More {
                        static final int MAX = Limits.CODE * 2;

                        private More() {}
                    }

                    @ValueObject
                    record Rule(
                        @Length(maxLength = MAX) String a,
                        @Length(maxLength = Limits.CODE) String b,
                        @Pattern(1 + Limits.PREFIX) String c,
                        @RequiredWhen(property = "a", members = "x") @Nullable String d,
                        @AbsentWhen(property = "a", members = {"y", "z"}) @Nullable String e
                    ) {}
                    """,
                )["Rule"] as TypeDecl.Value
            ).properties

        // then
        assertThat(properties).containsExactlyEntriesOf(
            mapOf(
                "a" to Property(type = "string", maxLength = 6),
                "b" to Property(type = "string", maxLength = 3),
                "c" to Property(type = "string", pattern = "1x-"),
                "d" to Property(type = "string", nullable = true, requiredWhen = mapOf("a" to listOf("x"))),
                "e" to Property(type = "string", nullable = true, absentWhen = mapOf("a" to listOf("y", "z"))),
            ),
        )
    }

    @Test
    fun `an int argument takes a byte, short or char, as javac converts it, and no long`() {
        // when
        val properties = (javaTypes(SIZED)["Sized"] as TypeDecl.Value).properties

        // then
        assertThat(properties.mapValues { it.value.maxLength ?: it.value.type }).containsExactlyEntriesOf(
            mapOf("a" to 10, "b" to 20, "c" to 65, "d" to 66, "e" to "decimal(10,2)"),
        )
        assertThat(javaFindings("@ValueObject\nrecord Bad(@Decimal(precision = 10L, scale = 2) BigDecimal e) {}"))
            .containsExactly("RIALTO-E003 Bad.e: @Decimal(precision = 10L) is not an int")
    }

    @Test
    fun `an annotation is checked against its declaration, as javac checks it`() {
        // expect
        assertThat(
            javaFindings(
                """
                @ValueObject
                record Checked(
                    @Length(80) String a,
                    @Length(maximum = 80) String b,
                    @Format("") String c
                ) {}
                """,
            ),
        ).containsExactly(
            "RIALTO-E003 Checked.a: @Length has no argument value",
            "RIALTO-E003 Checked.b: @Length has no argument maximum",
            "RIALTO-E003 Checked.c: @Format(value = \"\") is empty",
        )
    }

    @Test
    fun `an enum argument is an entry of its enum of Rialto, which only a static import brings by its own name`() {
        // when
        val types = buildFiles(ENUM_ARGUMENTS).valueOrFail().types
        val findings = buildFiles(mapOf("shop/Plain.java" to NO_ENUM_ARGUMENT)).diagnostics.map { it.message }

        // then
        assertThat(types.mapValues { (_, type) -> phases(type) }).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                "Star" to listOf(PropertyDefaultPhase.DECODE, PropertyDefaultPhase.BUSINESS),
                "Static" to listOf(PropertyDefaultPhase.DECODE),
                "All" to listOf(PropertyDefaultPhase.STORAGE),
                "Module" to listOf(PropertyDefaultPhase.BUSINESS),
            ),
        )
        assertThat(findings).containsExactly(
            "Plain.a: @Default needs a value in JSON and a phase: Phase.DECODE, Phase.BUSINESS or Phase.STORAGE",
        )
    }

    private companion object {
        /** Arguments of type `int` that are given as a `byte`, `short` or `char` constant, which javac 25 compiles. */
        val SIZED =
            """
            final class Small {
                static final byte B = 10;
                static final short S = 20;
                static final char C = 'A';

                private Small() {}
            }

            @ValueObject
            record Sized(
                @Length(maxLength = Small.B) String a,
                @Length(maxLength = Small.S) String b,
                @Length(maxLength = 'A') String c,
                @Length(maxLength = Small.C + 1) String d,
                @Decimal(precision = Small.B, scale = 2) BigDecimal e
            ) {}
            """

        /**
         * Phases written in every form that javac 25 compiles.
         *
         * There are two forms:
         *
         * - `Phase.X`, where `Phase` is imported with `*` or by `import module`, or is written with its full package.
         * - The entry alone, which a static import brings by name or with `*`.
         */
        val ENUM_ARGUMENTS =
            mapOf(
                "shop/Star.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.*;

                    @ValueObject
                    public record Star(
                        @Default(value = "1", phase = Phase.DECODE) int a,
                        @Default(value = "2", phase = dev.buijs.rialto.annotations.Phase.BUSINESS) int b
                    ) {}
                    """.trimIndent(),
                "shop/Static.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.Default;
                    import dev.buijs.rialto.annotations.ValueObject;
                    import static dev.buijs.rialto.annotations.Phase.DECODE;

                    @ValueObject
                    public record Static(@Default(value = "1", phase = DECODE) int a) {}
                    """.trimIndent(),
                "shop/All.java" to
                    """
                    package shop;

                    import dev.buijs.rialto.annotations.*;
                    import static dev.buijs.rialto.annotations.Phase.*;

                    @ValueObject
                    public record All(@Default(value = "1", phase = STORAGE) int a) {}
                    """.trimIndent(),
                "shop/Module.java" to
                    """
                    package shop;

                    import module dev.buijs.rialto.annotations;

                    @ValueObject
                    public record Module(@Default(value = "1", phase = Phase.BUSINESS) int a) {}
                    """.trimIndent(),
            )

        /** A non-static import of `Phase.*`, which brings no entry, so javac 25 cannot find `STORAGE`. */
        val NO_ENUM_ARGUMENT =
            """
            package shop;

            import dev.buijs.rialto.annotations.*;
            import dev.buijs.rialto.annotations.Phase.*;

            @ValueObject
            public record Plain(@Default(value = "1", phase = STORAGE) int a) {}
            """.trimIndent()
    }
}
