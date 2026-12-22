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
 * Example for a contract written by hand: `rialto { contract = file("contract.rialto.yaml") }`.
 *
 * Example for a contract exported from code:
 * `rialto { exportSources.from("src/main/kotlin", "src/main/java"); exportBase = file("base.rialto.yaml") }`.
 */
public abstract class RialtoExtension {
    /**
     * The contract, which is a single file or the root of a contract over several files (K5).
     *
     * With [exportSources], the default is the exported contract at [exportOutput]. Without them there is no default.
     */
    public abstract val contract: RegularFileProperty

    /** The annotated Kotlin or Java sources to export the contract from. When this is empty, nothing is exported. */
    public abstract val exportSources: ConfigurableFileCollection

    /**
     * The base contract that the export is merged into.
     *
     * The base holds what annotations do not describe, such as mappings. It is optional.
     */
    public abstract val exportBase: RegularFileProperty

    /** The file that the exported contract is written to. The default is `build/rialto/contract.rialto.yaml`. */
    public abstract val exportOutput: RegularFileProperty
}
