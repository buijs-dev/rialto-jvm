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

package dev.buijs.rialto.core.model.api

/**
 * A fact that the service publishes, declared under `events` (events profile, A).
 *
 * @property data the type of the payload
 * @property channel the channel in the AsyncAPI source on which the event is published
 */
public data class Event(
    val type: String,
    val source: String,
    val subject: String,
    val data: String,
    val channel: String,
    val mode: String,
    val description: String? = null,
)

/**
 * A stream that delivers [events] to browsers and apps, declared under `streams`.
 *
 * All events of the stream use the same [channel] and [transport].
 */
public data class EventStream(
    val events: List<String>,
    val channel: String,
    val transport: String,
    val replay: String,
    val resume: String? = null,
)

/**
 * What happens when a consumed event cannot be handled.
 *
 * @property attempts how often the event is delivered
 * @property deadLetter the channel in the AsyncAPI source that gets the event after the last attempt
 */
public data class EventDelivery(
    val attempts: Int,
    val deadLetter: String,
)

/**
 * An event that the service consumes, declared under `subscriptions`.
 *
 * The [handler] receives [event], and [delivery] holds the rules for its delivery.
 */
public data class EventSubscription(
    val event: String,
    val handler: String,
    val idempotent: Boolean = false,
    val ordered: Boolean = false,
    val delivery: EventDelivery,
)
