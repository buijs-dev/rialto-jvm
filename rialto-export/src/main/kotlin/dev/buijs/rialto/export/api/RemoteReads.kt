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

package dev.buijs.rialto.export.api

import dev.buijs.rialto.core.api.sources.RemoteAccess
import dev.buijs.rialto.core.api.sources.RemoteMode

/**
 * How an export reads the remote sources of its base.
 *
 * The [mode] decides how the lock and the cache are used:
 *
 * - [RemoteMode.LOCKED] reads pinned sources, and pins new ones.
 * - [RemoteMode.OFFLINE] only reads the cache, so each source must be pinned and cached.
 * - [RemoteMode.UPDATE] fetches every source again, and pins its current content.
 *
 * @property mode how the lock and the cache decide what is read
 * @property access how the remote sources are reached
 */
public data class RemoteReads(
    val mode: RemoteMode = RemoteMode.LOCKED,
    val access: RemoteAccess = RemoteAccess(),
)
