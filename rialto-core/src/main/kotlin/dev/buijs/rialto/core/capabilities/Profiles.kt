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

package dev.buijs.rialto.core.capabilities

/** The profiles of the specification, by the name a requirement carries, such as `domain` in `domain.entity`. */
internal object Profiles {
    const val AUTH: String = "auth"
    const val DOMAIN: String = "domain"
    const val ERRORS: String = "errors"
    const val EVENTS: String = "events"
    const val LIFECYCLE: String = "lifecycle"
    const val MAPPING: String = "mapping"
    const val PERSISTENCE: String = "persistence"
    const val PRESENTATION: String = "presentation"
    const val QUERY: String = "query"
    const val REST: String = "rest"
    const val VERSIONING: String = "versioning"
}
