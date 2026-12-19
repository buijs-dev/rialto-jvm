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

package dev.buijs.rialto.gradle.api

import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty

/**
 * The `rialto` extension, which names the contract or the sources to export it from.
 *
 * For a contract written by hand: `rialto { contract = file("contract.rialto.yaml") }`. For a contract exported from
 * code: `rialto { exportSources.from("src/main/kotlin", "src/main/java"); exportBase = file("base.rialto.yaml") }`.
 */
public abstract class RialtoExtension {
    /**
     * The contract: a single file, or the root of a contract over several files (K5).
     *
     * When there are [exportSources], it defaults to the exported contract, [exportOutput]; else it has no default.
     */
    public abstract val contract: RegularFileProperty

    /** Annotated Kotlin or Java sources to export the contract from (code-first); empty to export nothing. */
    public abstract val exportSources: ConfigurableFileCollection

    /** The base contract the export is merged into; it holds what annotations do not describe, such as mappings. */
    public abstract val exportBase: RegularFileProperty

    /** Where the exported contract is written; by default `build/rialto/contract.rialto.yaml`. */
    public abstract val exportOutput: RegularFileProperty
}
