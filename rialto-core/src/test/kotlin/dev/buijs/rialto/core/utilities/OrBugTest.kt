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
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class OrBugTest {
    @Test
    fun `a value that is present is returned`() {
        // expect
        assertThat("x".orBug("There is no value")).isEqualTo("x")
    }

    @Test
    fun `a null fails with the message`() {
        // given
        val missing: String? = null

        // expect
        assertThatThrownBy { missing.orBug("There is no value") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("There is no value")
    }
}
