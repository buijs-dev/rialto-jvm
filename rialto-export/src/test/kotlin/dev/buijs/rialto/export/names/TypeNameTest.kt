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

package dev.buijs.rialto.export.names

import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.ContractInfo
import dev.buijs.rialto.core.model.api.Property
import dev.buijs.rialto.core.model.api.TypeDecl
import dev.buijs.rialto.export.ExportTestBase
import dev.buijs.rialto.export.valueOrFail
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Tests that the type of a property names the class the Kotlin compiler finds for it. */
class TypeNameTest : ExportTestBase() {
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
    fun `a class or type alias that the name cannot see is passed over, as kotlinc does`() {
        // when
        val types = buildFiles(INVISIBLE).valueOrFail().types

        // then
        assertThat(types.filterValues { it is TypeDecl.Enum }).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                "A" to TypeDecl.Enum(members = listOf("IMPORTED")),
                "B" to TypeDecl.Enum(members = listOf("PACKAGE")),
                "C" to TypeDecl.Enum(members = listOf("COMPANION")),
                "D" to TypeDecl.Enum(members = listOf("PACKAGE")),
                "E" to TypeDecl.Enum(members = listOf("IMPORTED")),
                "F" to TypeDecl.Enum(members = listOf("IMPORTED")),
            ),
        )
    }

    @Test
    fun `a type is the class its name stands for where it is written, as the compiler finds it`() {
        // given
        val base =
            Contract(
                rialto = "1.0.0",
                info = ContractInfo("base", "1.0.0"),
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
                "(Annotate Address for export, such as with @ValueObject)",
            "RIALTO-E001 Shop.kt:11:1 Order.addresses: the type 'List<Address>' has no contract type " +
                "(Annotate Address for export, such as with @ValueObject)",
            "RIALTO-E001 Shop.kt:11:1 Order.length: the type 'Duration' has no contract type " +
                "(Annotate Duration for export, such as with @ValueObject)",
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

    private companion object {
        /**
         * Classes with the same name in two packages, verified with kotlinc. The imports tell the compiler which one is
         * meant.
         */
        val NAMESAKES =
            mapOf(
                "Billing.kt" to
                    """
                    package billing

                    import dev.buijs.rialto.annotations.*

                    @Union("kind")
                    sealed interface Payment

                    @ValueObject
                    data class Cash(val amount: Int) : Payment

                    @ValueObject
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

                    @ValueObject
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

        /**
         * Classes of the sources that export no type.
         *
         * - `Address` has the same name as another class, which is exported.
         * - `Duration` stands beside `kotlin.time.Duration`, which is imported as `Elapsed`.
         * - `Box<T>` is a generic value, used as `Box<String>`.
         */
        val UNEXPORTED =
            mapOf(
                "Billing.kt" to
                    """
                    package billing

                    import dev.buijs.rialto.annotations.*

                    @ValueObject
                    data class Address(val street: String, val iban: String)
                    """.trimIndent(),
                "Shop.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*
                    import kotlin.time.Duration as Elapsed

                    class Address(val city: String)

                    class Duration(val days: Int, val hours: Int)

                    @ValueObject
                    data class Order(val address: Address, val addresses: List<Address>, val length: Duration, val elapsed: Elapsed)

                    @Shape(Address::class)
                    data class NewAddress(val city: String)

                    @Shape(Duration::class)
                    data class NewDuration(val days: Int)

                    @ValueObject
                    data class Box<T>(val label: String)

                    @ValueObject
                    data class Crate(val box: Box<String>)
                    """.trimIndent(),
            )

        /**
         * A class `Duration` and a class `Outer` in the unnamed package, verified with kotlinc 2.4.21.
         *
         * An import by name of `java.time.Duration` goes before the class `Duration`, even within the unnamed package
         * itself. `import Outer` brings the class `Outer` into another package.
         */
        val UNNAMED_PACKAGE =
            mapOf(
                "Root.kt" to
                    """
                    import dev.buijs.rialto.annotations.*

                    @ValueObject
                    data class Duration(val seconds: Long)

                    class Outer {
                        @ValueObject
                        data class Inner(val x: String)
                    }
                    """.trimIndent(),
                "Parcel.kt" to
                    """
                    import dev.buijs.rialto.annotations.*
                    import java.time.Duration

                    @ValueObject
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

                    @ValueObject
                    data class Order(
                        val pause: Duration,
                        val inner: Outer.Inner,
                    )
                    """.trimIndent(),
            )

        /**
         * Classes of the unnamed package, named in another package without an import.
         *
         * kotlinc 2.4.21 does not resolve `Marker`. It does resolve `Outer.Inner`, unless a default import brings an
         * `Outer`. The export cannot tell whether one does, so it reads neither class.
         */
        val UNNAMED_PACKAGE_UNSEEN =
            mapOf(
                "Root.kt" to
                    """
                    import dev.buijs.rialto.annotations.*

                    @ValueObject
                    data class Marker(val x: String)

                    class Outer {
                        @ValueObject
                        data class Inner(val x: String)
                    }
                    """.trimIndent(),
                "shop/Order.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*

                    @ValueObject
                    data class Order(
                        val marker: Marker,
                        val inner: Outer.Inner,
                    )
                    """.trimIndent(),
            )

        /**
         * Enum classes with the same name in the package and in a companion, verified with kotlinc 2.4.21.
         *
         * Kotlin finds the enum in the companion of the class where the name is written, or of a class around it. The
         * companion may have a name. An enum nested in the class itself goes first.
         *
         * Kotlin does not find an enum in the companion of a superclass.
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

                    @ValueObject
                    data class Own(val a: A) {
                        companion object {
                            enum class A { COMPANION }
                        }
                    }

                    @ValueObject
                    data class Both(val b: B) {
                        enum class B { NESTED }

                        companion object {
                            enum class B { COMPANION }
                        }
                    }

                    class Outer {
                        @ValueObject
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

                    @ValueObject
                    class Extends(val d: D) : Base()
                    """.trimIndent(),
            )

        /** Classes that a name in `shop/Seen.kt` cannot see, each with one of the same name that it can. */
        val INVISIBLE =
            mapOf(
                "shop/Hidden.kt" to "package shop\n\nprivate enum class A { HIDDEN }\n",
                "other/Other.kt" to
                    "package other\n\nenum class A { IMPORTED }\n\nenum class E { IMPORTED }\n\n" +
                    "enum class F { IMPORTED }\n\nclass Nest {\n    private enum class F { NESTED }\n}\n",
                "internal/E.java" to "package internal;\n\nenum E { INTERNAL }\n",
                "shop/Seen.kt" to
                    """
                    package shop

                    import dev.buijs.rialto.annotations.*
                    import internal.*
                    import other.*
                    import other.Nest.*

                    enum class B { PACKAGE }

                    enum class C { PACKAGE }

                    enum class D { PACKAGE }

                    open class Base {
                        private enum class B { NESTED }

                        private typealias D = String
                    }

                    @ValueObject
                    class Seen(val a: A, val b: B, val d: D, val e: E, val f: F) : Base()

                    @ValueObject
                    class Own(val c: C) {
                        companion object {
                            private enum class C { COMPANION }
                        }
                    }
                    """.trimIndent(),
            )

        /** A class `other.String` from `import other.*`. Kotlin 2.4.21 finds `kotlin.String` before it. */
        val BUILT_IN =
            mapOf(
                "String.kt" to "package other\n\nclass String\n",
                "Name.kt" to
                    "package example\n\nimport dev.buijs.rialto.annotations.*\nimport other.*\n\n" +
                    "@ValueObject\ndata class Name(val text: String)\n",
            )
    }
}
