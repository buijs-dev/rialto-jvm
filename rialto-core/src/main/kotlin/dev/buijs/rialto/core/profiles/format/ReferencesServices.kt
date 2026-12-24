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

package dev.buijs.rialto.core.profiles.format

import dev.buijs.rialto.core.model.ContractKeys
import dev.buijs.rialto.core.model.api.Contract
import dev.buijs.rialto.core.model.api.OperationRest
import dev.buijs.rialto.core.validation.Pointer

/**
 * Returns the references of the `operations` section.
 *
 * Each operation can refer to:
 * - the REST operations it binds to
 * - its input and output
 * - the type of its subject
 * - the successor of a deprecated operation
 * - the events it emits
 * - the operation that counts its list
 */
internal fun Contract.operationReferences(): List<Reference> =
    collectReferences {
        operations.forEach { (name, operation) ->
            val at = Pointer.of(ContractKeys.OPERATIONS, name)
            rest(operation.rest, at / ContractKeys.REST)
            data(operation.input, at / ContractKeys.INPUT)
            data(operation.outputType, at / ContractKeys.OUTPUT)

            // The short form `subject: Type` is located at the subject itself, the long form at its type.
            val subject = operation.subject
            type(
                name = subject?.type,
                at =
                    if (subject?.by == null) {
                        at / ContractKeys.SUBJECT
                    } else {
                        at / ContractKeys.SUBJECT / ContractKeys.TYPE
                    },
            )

            operation(
                name = operation.deprecated?.successor,
                at = at / ContractKeys.DEPRECATED / ContractKeys.SUCCESSOR,
            )
            each(ReferenceKind.EVENT, operation.emits, at / ContractKeys.EMITS)
            operation(
                name = operation.list?.count?.operation,
                at = at / ContractKeys.LIST / ContractKeys.COUNT / ContractKeys.OPERATION,
            )
        }
    }

/** Adds the OpenAPI operation that [rest] names, or the one of each source at the name of that source. */
private fun ReferenceCollector.rest(
    rest: OperationRest?,
    at: Pointer,
) {
    when (rest) {
        is OperationRest.Single -> restOperation(rest.ref, at)
        is OperationRest.PerSource -> rest.refs.forEach { (source, ref) -> restOperation(ref, at / source, source) }
        null -> Unit
    }
}

/**
 * Returns the references of the `events`, `streams` and `subscriptions` sections.
 *
 * - An event refers to its data and its channel.
 * - A stream refers to its events and its channel.
 * - A subscription refers to its event and its dead-letter channel.
 *
 * Channels point into an AsyncAPI source.
 */
internal fun Contract.eventReferences(): List<Reference> =
    collectReferences {
        events.forEach { (name, event) ->
            val at = Pointer.of(ContractKeys.EVENTS, name)
            data(event.data, at / ContractKeys.DATA)
            external(
                reference = event.channel,
                at = at / ContractKeys.CHANNEL,
                use = ReferenceSourceUse.ASYNCAPI,
            )
        }

        streams.forEach { (name, stream) ->
            val at = Pointer.of(ContractKeys.STREAMS, name)
            each(ReferenceKind.EVENT, stream.events, at / ContractKeys.EVENTS)
            external(
                reference = stream.channel,
                at = at / ContractKeys.CHANNEL,
                use = ReferenceSourceUse.ASYNCAPI,
            )
        }

        subscriptions.forEach { (name, subscription) ->
            val at = Pointer.of(ContractKeys.SUBSCRIPTIONS, name)
            event(subscription.event, at / ContractKeys.EVENT)
            external(
                reference = subscription.delivery.deadLetter,
                at = at / ContractKeys.DELIVERY / ContractKeys.DEAD_LETTER,
                use = ReferenceSourceUse.ASYNCAPI,
            )
        }
    }

/**
 * Returns the references of the `mappings` section.
 *
 * The source and target of a mapping are each a type or shape of the contract, or a schema in a source.
 */
internal fun Contract.mappingReferences(): List<Reference> =
    collectReferences {
        mappings.forEachIndexed { index, mapping ->
            val at = Pointer.of(ContractKeys.MAPPINGS, index)
            dataOrSchema(mapping.source, at / ContractKeys.SOURCE)
            dataOrSchema(mapping.target, at / ContractKeys.TARGET)
        }
    }
