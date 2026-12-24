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
package dev.buijs.rialto.core.utilities

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Tests the name of a file as its directory lists it, also on a file system that does not ignore case. */
class ListedNameTest {
    @Test
    fun `another spelling of a file is its name in the directory, when it is the same file`() {
        // given
        val listed = listOf("Shop.yaml", "other.yaml")

        // expect
        assertThat(nameIn(listed, given = "Shop.yaml") { false }).isEqualTo("Shop.yaml")
        assertThat(nameIn(listed, given = "shop.yaml") { true }).isEqualTo("Shop.yaml")
        assertThat(nameIn(listed, given = "shop.yaml") { false }).isEqualTo("shop.yaml")
        assertThat(nameIn(listed, given = "new.yaml") { true }).isEqualTo("new.yaml")
    }
}
