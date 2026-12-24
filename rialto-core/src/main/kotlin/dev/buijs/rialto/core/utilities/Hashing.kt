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

import java.security.MessageDigest

private val SHA256 = Regex("[0-9a-f]{64}")

/**
 * Returns the SHA-256 of [bytes] in lower-case hex.
 *
 * The lock of a contract pins its remote sources with this hash, and the cache uses it as a key.
 */
internal fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** Checks whether [text] is a SHA-256 as [sha256] writes it, which is 64 lower-case hex digits. */
internal fun isSha256(text: String): Boolean = SHA256.matches(text)
