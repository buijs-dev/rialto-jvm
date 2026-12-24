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

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Tests that [JavaModules] finds the same classes as javac 25 for modules and packages of the JDK and Rialto. */
class JavaModulesTest {
    @Test
    fun `a module brings the public classes of the packages it exports, also of the modules it requires transitively`() {
        // expect
        assertThat(JavaModules.classes("java.base", "Pattern")).containsExactly("java.util.regex.Pattern")
        assertThat(JavaModules.classes("java.base", "Pattern")).containsExactly("java.util.regex.Pattern")
        assertThat(JavaModules.classes("java.se", "Shape")).containsExactly("java.awt.Shape")
        assertThat(JavaModules.classes("java.se", "Reference"))
            .containsExactly("java.lang.ref.Reference", "javax.naming.Reference", "javax.xml.crypto.dsig.Reference")
        assertThat(JavaModules.classes("java.base", "Length")).isEmpty()
    }

    @Test
    fun `a class that is not public is not brought, and a module outside the JDK cannot be told`() {
        // expect
        assertThat(JavaModules.classes("java.base", "Shutdown")).isEmpty()
        assertThat(JavaModules.classes("com.acme.lib", "Pattern")).isNull()
    }

    @Test
    fun `an import with a wildcard brings a class of a package of the JDK or of Rialto, and cannot be told otherwise`() {
        // expect
        assertThat(JavaModules.brings("java.util.regex", "Pattern")).isTrue()
        assertThat(JavaModules.brings("java.util.regex", "Length")).isFalse()
        assertThat(JavaModules.brings(JavaModules.RIALTO, "RoleKind")).isTrue()
        assertThat(JavaModules.brings(JavaModules.RIALTO, "UUID")).isFalse()
        assertThat(JavaModules.brings("java.util.Map", "Entry")).isNull()
        assertThat(JavaModules.brings("com.acme", "Pattern")).isNull()
    }

    @Test
    fun `the module of Rialto brings its annotations and the enums of their arguments`() {
        // expect
        assertThat(
            JavaModules.classes(JavaModules.RIALTO, "Phase"),
        ).containsExactly("dev.buijs.rialto.annotations.Phase")
        assertThat(JavaModules.classes(JavaModules.RIALTO, "UUID")).isEmpty()
    }

    @Test
    fun `a package of the JDK has a class when it is public`() {
        // expect
        assertThat(JavaModules.inPackage("java.util.regex", "Pattern")).isTrue()
        assertThat(JavaModules.inPackage("java.lang", "Shutdown")).isFalse()
        assertThat(JavaModules.inPackage("com.acme", "Pattern")).isFalse()
    }
}
