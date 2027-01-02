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

/**
 * Returns this value, which an earlier check or the code itself guarantees to be present.
 *
 * A null is therefore a bug in this library and not a mistake in a contract. The [message] says which guarantee is
 * broken.
 *
 * This function is not `inline`. The branch for null then exists only here, where a test covers it, and not at each
 * call, where nothing can reach it.
 *
 * @throws IllegalStateException when this value is null
 */
internal fun <T : Any> T?.orBug(message: String): T = this ?: error(message)
