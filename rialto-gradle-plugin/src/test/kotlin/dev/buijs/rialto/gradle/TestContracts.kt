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

package dev.buijs.rialto.gradle

import java.io.File

/**
 * Returns the directory of the test contracts of the plugin tests, `src/test/resources/contracts`.
 *
 * The files are copies of `valid/minimal.yaml`, `invalid/unknown-type.yaml` and `valid/fragments` from the test
 * contracts of the specification. The plugin tests only check the wiring of the tasks. The tests of rialto-core and
 * rialto-cli check the rules against all test contracts.
 */
internal fun testContracts(): File =
    File(requireNotNull(object {}.javaClass.getResource("/contracts")) { "There are no test contracts" }.toURI())
