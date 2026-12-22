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

package dev.buijs.rialto.core.api

import dev.buijs.rialto.core.api.document.LocatedDocument
import dev.buijs.rialto.core.api.model.Contract
import dev.buijs.rialto.core.document.ContractMapper
import dev.buijs.rialto.io.api.writeAtomically
import tools.jackson.databind.node.ObjectNode
import java.nio.file.Path
import kotlin.io.path.createDirectories

/**
 * Writes a [Contract] from memory as a document of the contract format.
 *
 * This is the counterpart of validation, which reads a document into the model. Use it in code that builds or changes a
 * contract. Reading the written document gives the same model again, including its top-level extension keys.
 *
 * The model does not hold extension keys below the top level. To keep those, change the document tree that was read and
 * write that tree with `write(ObjectNode, Path)`.
 */
public object ContractWriter {
    /** Returns the YAML text of [contract], in declaration order, without absent and empty values. */
    public fun write(contract: Contract): String = ContractMapper.yaml.writeValueAsString(contract)

    /** Returns the document tree of [contract], in declaration order, without absent and empty values. */
    public fun document(contract: Contract): ObjectNode = ContractMapper.yaml.valueToTree(contract)

    /**
     * Writes [contract] to [file], as JSON when the name of [file] ends in `.json` and otherwise as YAML.
     *
     * @throws java.io.IOException when [file] or its directory cannot be written
     */
    public fun write(
        contract: Contract,
        file: Path,
    ): Unit = write(document(contract), file)

    /**
     * Writes [document], the tree of a contract, to [file] with every key it holds, in their order.
     *
     * The format is JSON when the name of [file] ends in `.json`, otherwise YAML. Reading uses the same rule. The
     * directory of [file] is created when it does not exist.
     *
     * [file] is replaced in one step, so a reader never sees a half-written file. This only holds where the file system
     * can rename atomically.
     *
     * @throws java.io.IOException when [file] or its directory cannot be written
     */
    public fun write(
        document: ObjectNode,
        file: Path,
    ) {
        file.toAbsolutePath().parent.createDirectories()
        val writer =
            if (LocatedDocument.isJson(file)) {
                ContractMapper.json.writerWithDefaultPrettyPrinter()
            } else {
                ContractMapper.yaml.writer()
            }

        file.writeAtomically(writer.writeValueAsBytes(document))
    }
}
